package nexus.io.openai.client;

import nexus.io.openai.chat.ChatResponseUsage;

/** One stream ends with at most one of onComplete, onCancel or onError. */
public interface ChatStreamHandler {
  /** Return false to cancel upstream. Content is empty for reasoning-only chunks. */
  boolean onDelta(String content, String reasoning);

  void onUsage(ChatResponseUsage usage);

  void onComplete();

  void onCancel();

  void onError(String message);
}
