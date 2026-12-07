package com.aid.media.provider.impl;

import com.aid.common.exception.ServiceException;
import com.aid.common.utils.ProviderEndpointUtils;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.constants.MinimaxH3Constants;
import com.aid.media.dto.MediaImageGenerateRequest;
import com.aid.media.dto.MediaTextGenerateRequest;
import com.aid.media.dto.MediaTextGenerateRequest.TextContentPart;
import com.aid.media.provider.BoundedResponseBody;
import com.aid.media.provider.MiniMaxH3ImageOptions;
import com.aid.media.provider.MinimaxH3StatusMapper;
import com.aid.media.provider.ProviderSubmissionFailures;
import com.aid.media.provider.ProviderSubmitResult;
import com.aid.media.provider.ProviderTaskResult;
import com.aid.media.provider.TextExecutionTransportScope;
import com.aid.media.provider.TextProviderClient;
import com.aid.media.provider.TextStreamCallbacks;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/** Official synchronous image and asynchronous video prompt enhancement endpoints. */
@Component
public class MinimaxH3ContextIrClient implements TextProviderClient {
    public static final String PROTOCOL = "minimax-h3-context-ir";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @Override
    public String protocol() { return PROTOCOL; }

    @Override
    public boolean supportsNativeNonStream(MediaTextGenerateRequest request) { return true; }

    @Override
    public void validateRequest(AiModelConfigVo config, MediaTextGenerateRequest request) {
        buildBody(config, request);
    }

    @Override
    public void validateProviderConfiguration(AiModelConfigVo config, MediaTextGenerateRequest request) {
        if (config.getApiKey() == null || config.getApiKey().isBlank())
            throw new ServiceException("MiniMax 密钥未配置");
        ProviderEndpointUtils.buildSubmitUrl(config.getBaseUrl(), config.getApiSuffix());
        if (!isImage(config)) ProviderEndpointUtils.normalizeTaskQueryTemplate(config.getTaskQuerySuffix());
    }

    @Override
    public ProviderSubmitResult submit(AiModelConfigVo config, MediaTextGenerateRequest request,
                                       Consumer<String> textObserver, Consumer<String> reasoningObserver,
                                       Consumer<String> providerReasoningObserver, Function<String, String> previewProjector) {
        var body = buildBody(config, request);
        try {
            validateProviderConfiguration(config, request);
            var http = connect(config, ProviderEndpointUtils.buildSubmitUrl(config.getBaseUrl(), config.getApiSuffix()))
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body))).build();
            var reply = TextExecutionTransportScope.send(HTTP, http, BoundedResponseBody.utf8(524_288, 65_536));
            String raw = reply.body().body();
            if (reply.statusCode() < 200 || reply.statusCode() >= 300)
                return ProviderSubmissionFailures.httpResponse(reply.statusCode(), raw, config.getModelCode());
            if (!reply.body().complete()) return ProviderSubmissionFailures.unknownResponse("MiniMax 提示词响应超限");
            if (!isImage(config)) return MinimaxH3VideoProviderClient.parseSubmitResponse(reply.statusCode(), raw);
            var result = imageResult(JSON.readTree(raw));
            if (result.getDirectText() != null && textObserver != null) textObserver.accept(result.getDirectText());
            return result;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return ProviderSubmissionFailures.unknownResponse("MiniMax 提示词请求已中断");
        } catch (IOException ex) {
            return ProviderSubmissionFailures.unknownResponse("MiniMax 提示词请求结果待确认");
        }
    }

    @Override
    public void streamChat(AiModelConfigVo config, MediaTextGenerateRequest request, TextStreamCallbacks callbacks) {
        if (!isImage(config)) {
            callbacks.onError("视频提示词增强请使用异步文本生成接口", null);
            return;
        }
        var result = submit(config, request);
        if (result.getDirectText() == null) {
            callbacks.onError("MiniMax 图片提示词增强未返回结果", null);
            return;
        }
        callbacks.onUsage(result.getUsage());
        callbacks.onDelta(result.getDirectText());
        callbacks.onComplete();
    }

    @Override
    public ProviderTaskResult query(AiModelConfigVo config, String providerTaskId) {
        if (isImage(config)) return unknown();
        try {
            String url = ProviderEndpointUtils.buildTaskQueryUrl(
                    config.getBaseUrl(), config.getTaskQuerySuffix(), providerTaskId);
            var reply = TextExecutionTransportScope.send(HTTP, connect(config, url).GET().build(),
                    BoundedResponseBody.utf8(524_288, 65_536));
            if (reply.statusCode() < 200 || reply.statusCode() >= 300 || !reply.body().complete()) return unknown();
            return videoResult(JSON.readTree(reply.body().body()), providerTaskId);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return unknown();
        } catch (IOException | IllegalArgumentException ex) {
            return unknown();
        }
    }

    private static HttpRequest.Builder connect(AiModelConfigVo config, String url) {
        return HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + config.getApiKey().trim())
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(isImage(config) ? 610 : 120));
    }

    static ProviderSubmitResult imageResult(JsonNode result) {
        if (result == null || !result.isObject())
            return ProviderSubmissionFailures.unknownResponse("MiniMax 图片提示词响应无效");
        if (result.path("error").isObject())
            return ProviderSubmissionFailures.reportedFailure(result.toString(), "MiniMax-H3-Image");
        JsonNode input = result.path("usage").path("input_tokens");
        String prompt = result.path("revised_prompt").asText("");
        if (prompt.isBlank() || !validTokens(input))
            return ProviderSubmissionFailures.unknownResponse("MiniMax 未返回完整提示词或用量");
        return ProviderSubmitResult.builder().directText(prompt).rawResponse(compactResultMetadata(result.toString()))
                .usage(Map.of("input_tokens", input.intValue(), "output_tokens", 0, "total_tokens", input.intValue()))
                .build();
    }

    /** Retains only the suggested ratio across standard task compaction. */
    public static String compactResultMetadata(String raw) {
        String ratio = suggestedAspectRatio(raw);
        return ratio == null ? "" : "{\"aspect_ratio\":\"" + ratio + "\"}";
    }

    public static String suggestedAspectRatio(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            var root = JSON.readTree(raw);
            if (root == null) return null;
            String ratio = root.path("aspect_ratio").asText("");
            if (!ratio.matches("[1-9][0-9]{0,2}:[1-9][0-9]{0,2}")) return null;
            String[] parts = ratio.split(":");
            int width = Integer.parseInt(parts[0]);
            int height = Integer.parseInt(parts[1]);
            return Math.max(width, height) <= 300 && Math.max(width, height) <= 3 * Math.min(width, height)
                    ? ratio : null;
        } catch (IOException ex) {
            return null;
        }
    }

    static ProviderTaskResult videoResult(JsonNode result, String taskId) {
        if (result == null) return unknown();
        JsonNode task = result.path("task").isObject() ? result.path("task") : result;
        if (!taskId.equals(task.path("id").asText()) || !"MiniMax-H3".equals(task.path("model").asText())
                || !"h3_context_ir".equals(task.path("task_type").asText()) || !"text".equals(task.path("modality").asText()))
            return unknown();
        String status = task.path("status").asText();
        if (!MinimaxH3StatusMapper.isKnown(status)) return unknown();
        var reply = ProviderTaskResult.builder().status(MinimaxH3StatusMapper.normalize(status))
                .querySuccessful(true).providerStatus(status).terminalConfirmed(MinimaxH3StatusMapper.isTerminal(status));
        if ("succeeded".equals(status)) {
            String prompt = task.path("content").path("prompt").asText("");
            JsonNode input = task.path("usage").path("prompt_tokens");
            JsonNode output = task.path("usage").path("completion_tokens");
            if (prompt.isBlank() || !validTokens(input) || !validTokens(output)) return unknown();
            reply.resultText(prompt)
                    .usage(Map.of("input_tokens", input.intValue(), "output_tokens", output.intValue(),
                            "total_tokens", (long) input.intValue() + output.intValue()));
        } else if (MinimaxH3StatusMapper.isTerminal(status)) {
            reply.errorMessage("MiniMax 提示词增强失败");
        }
        return reply.build();
    }

    private static ProviderTaskResult unknown() {
        return ProviderTaskResult.builder().status("PROCESSING").querySuccessful(false).terminalConfirmed(false).build();
    }

    private static boolean validTokens(JsonNode value) {
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0;
    }

    private static boolean isImage(AiModelConfigVo config) {
        return MiniMaxH3ImageOptions.matches(config.getRealModelCode());
    }

    static Map<String, Object> buildBody(AiModelConfigVo config, MediaTextGenerateRequest request) {
        boolean image = isImage(config);
        if (!image && !MinimaxH3Constants.REAL_MODEL_CODE.equals(config.getRealModelCode()))
            throw new ServiceException("MiniMax 提示词增强模型无效");
        String prompt = request.getPrompt() == null ? "" : request.getPrompt().strip();
        List<TextContentPart> materials = new ArrayList<>();
        List<MediaTextGenerateRequest.TextMessageItem> messages = request.getMessages();
        if (messages != null && !messages.isEmpty()) {
            if (messages.size() != 1 || !"user".equals(messages.get(0).getRole()) || !prompt.isEmpty())
                throw new ServiceException("提示词增强需要单条用户输入");
            var message = messages.get(0);
            prompt = message.getContent() == null ? "" : message.getContent().strip();
            if (message.getParts() != null) {
                for (var part : message.getParts()) {
                    if (!"text".equals(part.getType())) materials.add(part);
                    else if (part.getText() != null && !part.getText().isBlank())
                        prompt = (prompt + "\n" + part.getText()).strip();
                }
            }
        }
        if (prompt.isBlank() || prompt.codePointCount(0, prompt.length()) > (image ? 32000 : 7000))
            throw new ServiceException("提示词长度超出 MiniMax 增强接口限制");
        Map<String, Object> options = request.getOptions() == null ? Map.of() : request.getOptions();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.getRealModelCode());
        if (image) {
            body.put("prompt", prompt);
            if (materials.size() > 16 || materials.stream().anyMatch(part -> !"image".equals(part.getType())))
                throw new ServiceException("图片提示词增强最多支持 16 张参考图");
            if (!materials.isEmpty()) body.put("images",
                    materials.stream().map(part -> Map.of("image_url", assetUrl(part))).toList());
            var sizing = new MediaImageGenerateRequest();
            sizing.setPrompt(prompt);
            Map<String, Object> sizeOptions = new LinkedHashMap<>();
            for (String field : List.of("size", "aspect_ratio", "area")) {
                if (options.containsKey(field)) sizeOptions.put(field, options.get(field));
            }
            sizing.setOptions(sizeOptions);
            var resolved = MiniMaxH3ImageOptions.resolve(sizing, 1, !materials.isEmpty());
            for (String field : List.of("size", "aspect_ratio", "area")) {
                if (resolved.containsKey(field)) body.put(field, resolved.get(field));
            }
            return body;
        }
        body.put("content", videoContent(prompt, materials, options));
        Object seconds = options.getOrDefault("duration", 5);
        if (!(seconds instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < 4 || n.intValue() > 15)
            throw new ServiceException("视频提示词增强时长须为 4 至 15 秒的整数");
        body.put("duration", seconds);
        boolean frames = !"reference".equals(options.getOrDefault("frameMode", "reference"));
        Object ratio = options.getOrDefault("ratio", materials.isEmpty() ? "16:9" : "adaptive");
        if (!MinimaxH3Constants.RATIOS.contains(ratio) || (materials.isEmpty() && "adaptive".equals(ratio)))
            throw new ServiceException("视频提示词增强比例不支持");
        body.put("ratio", frames ? "adaptive" : ratio);
        return body;
    }

    private static List<Map<String, Object>> videoContent(String prompt, List<TextContentPart> media, Map<String, Object> options) {
        Object mode = options.getOrDefault("frameMode", "reference");
        List<String> frames = switch (String.valueOf(mode)) {
            case "first" -> List.of("first_frame");
            case "last" -> List.of("last_frame");
            case "first_last" -> List.of("first_frame", "last_frame");
            case "reference" -> List.of();
            default -> throw new ServiceException("首尾帧模式无效");
        };
        if ((!frames.isEmpty() && (media.size() != frames.size()
                || media.stream().anyMatch(item -> !"image".equals(item.getType())))) || media.size() > 12) {
            throw new ServiceException("首尾帧或参考素材数量无效");
        }
        var content = new ArrayList<Map<String, Object>>();
        content.add(Map.of("type", "text", "text", prompt));
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Double> durations = new LinkedHashMap<>();
        for (int index = 0; index < media.size(); index++) {
            var part = media.get(index);
            String kind = part.getType();
            if (!Set.of("image", "video", "audio").contains(kind))
                throw new ServiceException("视频提示词增强仅支持图片、视频或音频");
            int count = counts.merge(kind, 1, Integer::sum);
            if (count > ("image".equals(kind) ? 9 : 3))
                throw new ServiceException("视频提示词增强素材数量超限");
            Double seconds = part.getDurationSeconds();
            if (!"image".equals(kind) && seconds != null
                    && (!Double.isFinite(seconds) || seconds < 2 || durations.merge(kind, seconds, Double::sum) > 15)) {
                throw new ServiceException("参考音视频时长须为 2 至 15 秒，同类总时长不超过 15 秒");
            }
            String field = kind + "_url";
            String role = frames.isEmpty() ? "reference_" + kind : frames.get(index);
            content.add(Map.of("type", field, field, Map.of("url", assetUrl(part)), "role", role));
        }
        return content;
    }

    private static String assetUrl(TextContentPart part) {
        String url = part.getUrl();
        if (url == null || !url.startsWith("https://")) throw new ServiceException("请使用已登记的 HTTPS 素材");
        return url;
    }
}
