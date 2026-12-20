package nexus.io.openai.client;

import static org.junit.Assert.*;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.Test;

import com.alibaba.fastjson2.JSON;
import com.sun.net.httpserver.HttpServer;

import nexus.io.exception.GenerateException;
import nexus.io.image.UniImageClient;
import nexus.io.image.UniImageResponse;
import nexus.io.openai.chat.ChatResponseUsage;
import nexus.io.openai.image.OpenAiImageRequest;
import okhttp3.Request;
import okhttp3.sse.EventSource;

public class ChatStreamOfflineTest {
  private static final String DELTA = "{\"choices\":[{\"delta\":{\"content\":\"a\",\"reasoning_content\":\"b\"}}]}";
  private final List<String> events = new ArrayList<>();
  private final CountDownLatch end = new CountDownLatch(1);
  private int cancellations;
  private boolean keepGoing = true;
  private volatile String requestBody;

  private final ChatStreamHandler handler = new ChatStreamHandler() {
    public boolean onDelta(String content, String reasoning) {
      events.add(content + ":" + reasoning);
      return keepGoing;
    }

    public void onUsage(ChatResponseUsage usage) {
      events.add(usage.getPrompt_tokens() + "/" + usage.getTotal_tokens());
    }

    public void onCancel() {
      events.add("cancel");
      end.countDown();
    }

    public void onComplete() {
      events.add("complete");
      end.countDown();
    }

    public void onError(String message) {
      events.add("error:" + message);
      end.countDown();
    }
  };
  private final ChatStreamListener listener = new ChatStreamListener(handler);
  private final EventSource source = new EventSource() {
    public Request request() {
      return null;
    }

    public void cancel() {
      cancellations++;
      listener.onFailure(this, new IOException("cancelled"), null);
    }
  };

  private void send(String data) {
    listener.onEvent(source, null, null, data);
  }

  private void lateEvents() {
    send(DELTA);
    send("[DONE]");
    listener.onClosed(source);
    listener.onFailure(source, null, null);
    listener.handle(source).cancel();
  }

  @Test
  public void usageWithoutChoicesAndDone() {
    send("bad chunk");
    send("{\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}");
    send("{\"choices\":[{\"delta\":{\"reasoning_content\":\"thought\"}}]}");
    send(DELTA);
    send("{\"choices\":[],\"usage\":{\"prompt_tokens\":2,\"total_tokens\":5}}");
    send("[DONE]");
    lateEvents();
    assertEquals(Arrays.asList(":thought", "a:b", "2/5", "complete"), events);
  }

  @Test
  public void downstreamDisconnect() {
    keepGoing = false;
    send(DELTA);
    lateEvents();
    assertEquals(1, cancellations);
    assertEquals(Arrays.asList("a:b", "cancel"), events);
  }

  @Test
  public void explicitCancel() {
    listener.handle(source).cancel();
    lateEvents();
    assertEquals(1, cancellations);
    assertEquals(Arrays.asList("cancel"), events);
  }

  @Test
  public void failureWins() {
    listener.onFailure(source, new IOException("broken"), null);
    lateEvents();
    assertEquals(Arrays.asList("error:broken"), events);
  }

  private HttpServer server(String path, int status, String payload) throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/custom" + path, exchange -> {
      ByteArrayOutputStream body = new ByteArrayOutputStream();
      byte[] buffer = new byte[1024];
      int n;
      while ((n = exchange.getRequestBody().read(buffer)) != -1) {
        body.write(buffer, 0, n);
      }
      requestBody = body.toString("UTF-8");
      boolean authorized = "Bearer test".equals(exchange.getRequestHeaders().getFirst("Authorization"));
      byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", path.startsWith("/chat") ? "text/event-stream" : "application/json");
      exchange.sendResponseHeaders(authorized ? status : 401, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    });
    server.start();
    return server;
  }

  private String base(HttpServer server) {
    return "http://127.0.0.1:" + server.getAddress().getPort() + "/custom";
  }

  @Test
  public void identityAndCleanEof() throws Exception {
    HttpServer server = server("/chat/completions", 200, "data: " + DELTA + "\n\n");
    try {
      EventSource call = OpenAiClient.streamChat(base(server), "test", "{\"stream\":true}", true, handler);
      assertEquals("identity", call.request().header("Accept-Encoding"));
      assertTrue(end.await(5, TimeUnit.SECONDS));
      assertEquals(Arrays.asList("a:b", "complete"), events);
    } finally {
      server.stop(0);
    }
  }

  @Test
  public void defaultEncodingAndHttpFailure() throws Exception {
    HttpServer server = server("/chat/completions", 429, "slow down");
    try {
      EventSource call = OpenAiClient.streamChat(base(server), "test", "{}", false, handler);
      assertNull(call.request().header("Accept-Encoding"));
      assertTrue(end.await(5, TimeUnit.SECONDS));
      assertEquals(Arrays.asList("error:slow down"), events);
    } finally {
      server.stop(0);
    }
  }

  @Test
  public void customImageEndpoint() throws Exception {
    String payload = "{\"data\":[{\"url\":\"image\",\"b64_json\":\"YQ==\"}]}";
    HttpServer server = server("/images/generations", 200, payload);
    try {
      UniImageResponse result = UniImageClient.generateImage(base(server), "test", new OpenAiImageRequest("m", "draw", "8x8"));
      assertEquals("image", result.getImageUrl());
      assertEquals("YQ==", result.getB64Data());
      assertEquals(payload, result.getRawResponse());
      assertEquals("8x8", JSON.parseObject(requestBody).getString("size"));
      assertEquals(1, JSON.parseObject(requestBody).getIntValue("n"));
    } finally {
      server.stop(0);
    }
  }

  @Test
  public void customImageError() throws Exception {
    HttpServer server = server("/images/generations", 400, "invalid prompt");
    try {
      UniImageClient.generateImage(base(server), "test", new OpenAiImageRequest("m", "draw"));
      fail();
    } catch (GenerateException e) {
      assertEquals(base(server), e.getUrlPerfix());
      assertEquals(Integer.valueOf(400), e.getStatusCode());
      assertEquals("invalid prompt", e.getResponseBody());
    } finally {
      server.stop(0);
    }
  }
}
