package nexus.io.image;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import nexus.io.consts.ModelPlatformName;
import nexus.io.exception.GenerateException;
import nexus.io.gitee.GiteeConst;
import nexus.io.openai.consts.OpenAiConst;
import nexus.io.openai.image.OpenAiImageRequest;
import nexus.io.tio.utils.environment.EnvUtils;
import nexus.io.tio.utils.http.OkHttpClientPool;
import nexus.io.tio.utils.hutool.StrUtil;
import nexus.io.tio.utils.json.JsonUtils;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

public class UniImageClient {
  public static boolean debug = false;
  public static final String GITEE_API_URL = EnvUtils.get("GITEE_API_URL", GiteeConst.API_PREFIX_URL);
  public static final String OPENAI_API_URL = EnvUtils.get("OPENAI_API_URL", OpenAiConst.API_PREFIX_URL);

  /**
   * 
   * @param apiKey
   * @param bodyString
   * @return
   */
  public static Response generateImage(String baseUrl, String apiKey, String bodyString) {
    Map<String, String> header = new HashMap<>();
    if (StrUtil.isBlank(apiKey)) {
      throw new RuntimeException("api key can not empty");
    }
    header.put("Authorization", "Bearer " + apiKey);
    return generateImage(baseUrl, header, bodyString);
  }

  /**
   * 
   * @param baseUrl
   * @param requestHeaders
   * @param bodyString
   * @return
   */
  public static Response generateImage(String baseUrl, Map<String, String> requestHeaders, String bodyString) {

    OkHttpClient httpClient = OkHttpClientPool.get300HttpClient();

    RequestBody body = RequestBody.create(bodyString, MediaType.parse("application/json"));

    Headers headers = Headers.of(requestHeaders);

    String url = baseUrl + "/images/generations";
    Request request = new Request.Builder() //
        .url(url) //
        .method("POST", body).headers(headers) //
        .build();
    try {
      return httpClient.newCall(request).execute();
    } catch (IOException e) {
      throw new RuntimeException(e.getMessage(), e);
    }
  }

  public static UniImageResponse generateImage(UniImageRequest request) {
    String platform = request.getPlatform();
    String apiKey = request.getApiKey();
    String baseUrl = null;
    if (ModelPlatformName.GITEE.equals(platform)) {
      baseUrl = GITEE_API_URL;
      if (apiKey == null) {
        apiKey = EnvUtils.get("GITEE_API_KEY");
      }
    } else {
      baseUrl = OPENAI_API_URL;
      if (apiKey == null) {
        apiKey = EnvUtils.get("OPENAI_API_KEY");
      }
    }

    return generateImage(baseUrl, apiKey, new OpenAiImageRequest(request),
        ModelPlatformName.GITEE.equals(platform) ? ModelPlatformName.GITEE : ModelPlatformName.OPENAI);
  }

  public static UniImageResponse generateImage(String baseUrl, String apiKey, OpenAiImageRequest request) {
    return generateImage(baseUrl, apiKey, request, ModelPlatformName.OPENAI);
  }

  private static UniImageResponse generateImage(String baseUrl, String apiKey, OpenAiImageRequest request, String provider) {
    String requestBodyString = JsonUtils.toSkipNullJson(request);
    try (Response response = generateImage(baseUrl, apiKey, requestBodyString)) {
      String bodyString = response.body().string();
      if (response.isSuccessful()) {
        try {
          UniImageResponse result = JsonUtils.parse(bodyString, UniImageResponse.class);
          if (result != null) {
            result.setRawResponse(bodyString);
            return result;
          }
        } catch (RuntimeException ignored) {
          // Report invalid payloads with the same request context as HTTP errors.
        }
      }
      throw new GenerateException(provider, "LLM generated failed", baseUrl, requestBodyString,
          response.code(), bodyString);
    } catch (IOException e) {
      throw new RuntimeException(e);
    }
  }
}
