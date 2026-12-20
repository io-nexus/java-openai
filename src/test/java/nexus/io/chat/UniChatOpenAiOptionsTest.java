package nexus.io.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;

public class UniChatOpenAiOptionsTest {
  private JSONObject payload(UniChatRequest request) {
    return JSON.parseObject(ChatRequestUtils.toSkipNullJson(UniChatClient.toOpenAiRequest(request)));
  }

  @Test
  public void omitsStreamOptionsUnlessBothStreamAndUsageAreSpecified() {
    UniChatRequest request = new UniChatRequest().setStreamIncludeUsage(true);
    assertFalse(payload(request).containsKey("stream_options"));
    assertFalse(payload(request.setStream(false)).containsKey("stream_options"));
    assertFalse(payload(request.setStream(true).setStreamIncludeUsage(null)).containsKey("stream_options"));
    assertFalse(payload(new UniChatRequest().setStream(true)).containsKey("stream_options"));
  }

  @Test
  public void preservesExplicitUsageValuesOnlyOnStreamingRequests() {
    UniChatRequest request = new UniChatRequest().setStream(true);
    for (Boolean usage : new Boolean[] { true, false }) {
      JSONObject body = payload(request.setStreamIncludeUsage(usage));
      assertEquals(Boolean.TRUE, body.get("stream"));
      assertEquals(usage, body.getJSONObject("stream_options").get("include_usage"));
    }
    assertFalse(payload(request.setStream(false)).containsKey("stream_options"));
  }

  @Test
  public void acceptsPrefixOrFullEndpointWithoutDuplicatingThePath() {
    String prefix = "https://example.invalid/compatible-mode/v1";
    String endpoint = prefix + "/chat/completions";
    assertEquals(endpoint, ChatRequestUtils.chatCompletionsUrl(prefix));
    assertEquals(endpoint, ChatRequestUtils.chatCompletionsUrl(" " + prefix + "// "));
    assertEquals(endpoint, ChatRequestUtils.chatCompletionsUrl(endpoint));
    assertEquals(endpoint + "?api-version=1", ChatRequestUtils.chatCompletionsUrl(endpoint + "/?api-version=1"));
    assertEquals(endpoint + "?api-version=1", ChatRequestUtils.chatCompletionsUrl(prefix + "?api-version=1"));
  }
}
