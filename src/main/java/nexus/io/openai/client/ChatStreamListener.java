package nexus.io.openai.client;

import java.util.List;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONException;

import nexus.io.openai.chat.ChatResponseDelta;
import nexus.io.openai.chat.Choice;
import nexus.io.openai.chat.OpenAiChatResponse;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.sse.EventSource;
import okhttp3.sse.EventSourceListener;

final class ChatStreamListener extends EventSourceListener {
  private final ChatStreamHandler handler;
  private boolean finished;

  ChatStreamListener(ChatStreamHandler handler) {
    this.handler = handler;
  }

  EventSource handle(EventSource source) {
    return new EventSource() {
      public Request request() {
        return source.request();
      }

      public void cancel() {
        ChatStreamListener.this.cancel(source);
      }
    };
  }

  // Serialize explicit cancellation with OkHttp callbacks, including reentrant cancel().
  private synchronized void cancel(EventSource source) {
    if (!finished) {
      finished = true;
      try {
        source.cancel();
      } finally {
        handler.onCancel();
      }
    }
  }

  public synchronized void onEvent(EventSource source, String id, String type, String data) {
    if (finished) {
      return;
    }
    if ("[DONE]".equals(data.trim())) {
      try {
        onClosed(source);
      } finally {
        source.cancel();
      }
      return;
    }
    OpenAiChatResponse chunk;
    try {
      chunk = JSON.parseObject(data, OpenAiChatResponse.class);
    } catch (JSONException ignored) {
      // Ignore malformed chunks without logging user content.
      return;
    }
    if (chunk == null) {
      return;
    }
    if (chunk.getUsage() != null) {
      handler.onUsage(chunk.getUsage());
    }
    List<Choice> choices = chunk.getChoices();
    if (finished || choices == null || choices.isEmpty() || choices.get(0) == null) {
      return;
    }
    ChatResponseDelta delta = choices.get(0).getDelta();
    if (delta == null) {
      return;
    }
    String content = delta.getContent() == null ? "" : delta.getContent();
    String reasoning = delta.getReasoning_content();
    if (reasoning != null && reasoning.isEmpty()) {
      reasoning = null;
    }
    if ((!content.isEmpty() || reasoning != null) && !handler.onDelta(content, reasoning)) {
      cancel(source);
    }
  }

  public synchronized void onClosed(EventSource source) {
    if (!finished) {
      finished = true;
      handler.onComplete();
    }
  }

  public synchronized void onFailure(EventSource source, Throwable error, Response response) {
    if (finished) {
      return;
    }
    finished = true;
    String message = error == null ? "" : error.getMessage();
    try {
      if (response != null && response.body() != null) {
        message = response.body().string();
      }
    } catch (Exception ignored) {
      // Keep the transport error when the response body is unavailable.
    }
    handler.onError(message);
  }
}
