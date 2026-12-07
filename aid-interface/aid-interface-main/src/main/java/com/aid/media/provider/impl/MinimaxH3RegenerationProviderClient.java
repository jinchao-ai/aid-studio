package com.aid.media.provider.impl;

import com.aid.aid.domain.media.AidMediaTask;
import com.aid.aid.mapper.AidMediaTaskMapper;
import com.aid.common.aid.oss.util.MediaUrlResolver;
import com.aid.common.exception.ServiceException;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.constants.MinimaxH3Constants;
import com.aid.media.dto.MediaVideoGenerateRequest;
import com.aid.media.provider.MinimaxH3VideoRequestBuilder;
import com.aid.media.provider.ProviderSubmissionFailures;
import com.aid.media.provider.ProviderSubmitResult;
import com.aid.model.definition.ModelConfiguredRequestBody;
import com.aid.model.definition.ModelTaskRouteSnapshot;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Official 768P to 2K regeneration based on a successful, owned H3 generation. */
@Component
public class MinimaxH3RegenerationProviderClient extends MinimaxH3VideoProviderClient {
    public static final String PROTOCOL = "minimax-h3-regeneration";
    private final AidMediaTaskMapper tasks;
    private final MediaUrlResolver mediaUrls;

    public MinimaxH3RegenerationProviderClient(AidMediaTaskMapper tasks, MediaUrlResolver mediaUrls) {
        this.tasks = tasks;
        this.mediaUrls = mediaUrls;
    }

    @Override
    public String protocol() { return PROTOCOL; }

    @Override
    public boolean supportsProviderCode(String providerCode) { return false; }

    /** Resolves an owned source outside the provider's pure validation hook. */
    public void resolveSource(AiModelConfigVo config, MediaVideoGenerateRequest request) {
        var prepared = prepare(config, request);
        request.setDurationSeconds(prepared.seconds());
        request.setMiniMaxRegenerationInputSeconds(prepared.inputSeconds());
        request.setMiniMaxRegenerationInputImages(prepared.images());
        request.setMiniMaxRegenerationBody(prepared.body());
    }

    @Override
    public void validateRequest(AiModelConfigVo config, MediaVideoGenerateRequest request) {
        if (request.getMiniMaxRegenerationInputSeconds() == null)
            throw new ServiceException("请选择可验证的 H3 源任务");
    }

    @Override
    public ProviderSubmitResult submit(AiModelConfigVo config, MediaVideoGenerateRequest request) {
        if (request.getMiniMaxRegenerationBody() == null)
            throw ProviderSubmissionFailures.notSent("请选择可验证的 H3 源任务");
        validateBaseUrl(config);
        requireApiKey(config.getApiKey());
        try {
            var result = doPost(buildSubmitUrl(config), config.getApiKey(),
                    JSON.toJSONString(request.getMiniMaxRegenerationBody()));
            return parseSubmitResponse(result.statusCode(), result.body());
        } catch (RuntimeException ex) {
            return ProviderSubmissionFailures.unknownResponse("MiniMax 视频再生成提交结果待确认");
        }
    }

    private Prepared prepare(AiModelConfigVo config, MediaVideoGenerateRequest request) {
        if (!MinimaxH3Constants.REAL_MODEL_CODE.equals(config.getRealModelCode()))
            throw new ServiceException("MiniMax 视频再生成仅支持标准 H3");
        if (request.getUserId() == null || request.getProjectId() == null)
            throw new ServiceException("视频再生成需要用户和项目归属");
        Map<String, Object> options = request.getOptions() == null ? Map.of() : request.getOptions();
        Long localId = sourceId(options.get("sourceTaskId"));
        AidMediaTask source = tasks.selectOne(new LambdaQueryWrapper<AidMediaTask>()
                .select(AidMediaTask::getProviderTaskId, AidMediaTask::getProviderRouteSnapshotJson,
                        AidMediaTask::getRequestJson, AidMediaTask::getBillingSnapshotJson,
                        AidMediaTask::getOutputDurationSeconds, AidMediaTask::getOssUrl, AidMediaTask::getCreateTime)
                .eq(AidMediaTask::getId, localId).eq(AidMediaTask::getUserId, request.getUserId())
                .eq(AidMediaTask::getProjectId, request.getProjectId())
                .eq(AidMediaTask::getProtocol, MinimaxH3Constants.PROTOCOL_VIDEO)
                .eq(AidMediaTask::getMediaType, "VIDEO").eq(AidMediaTask::getStatus, "SUCCEEDED"));
        if (source == null || !ModelTaskRouteSnapshot.supports(source.getProviderRouteSnapshotJson()))
            throw new ServiceException("请选择当前项目中自己生成成功的 H3 768P 视频");
        JSONObject route = JSON.parseObject(source.getProviderRouteSnapshotJson());
        JSONObject billing = JSON.parseObject(source.getBillingSnapshotJson());
        MediaVideoGenerateRequest original = JSON.parseObject(source.getRequestJson(), MediaVideoGenerateRequest.class);
        if (original == null || billing == null || !MinimaxH3Constants.REAL_MODEL_CODE.equals(route.getString("realModelCode"))
                || !sourceIs768p(original)) throw new ServiceException("源视频不是标准 H3 768P 成片");
        Integer seconds = billing.getInteger("actualDurationSeconds");
        if (seconds == null && source.getOutputDurationSeconds() != null
                && source.getOutputDurationSeconds() >= 4 && source.getOutputDurationSeconds() <= 15) {
            seconds = source.getOutputDurationSeconds().intValue();
        }
        Integer inputSeconds = billing.getInteger("actualInputVideoSeconds");
        Integer images = billing.getInteger("actualInputImageCount");
        if (seconds == null || seconds < 4 || seconds > 15 || inputSeconds == null || inputSeconds < 0
                || images == null || images < 0) throw new ServiceException("源任务缺少已结算的时长或素材用量");

        var body = new LinkedHashMap<String, Object>();
        body.put("model", MinimaxH3Constants.REAL_MODEL_CODE);
        body.put("resolution", "2K");
        var audio = MinimaxH3VideoRequestBuilder.resolveGenerateAudio(request);
        if (audio != null) body.put("generate_audio", audio);
        if (options.get("aigc_watermark") instanceof Boolean watermark) body.put("aigc_watermark", watermark);
        Object mode = options.getOrDefault("regenerationMode", "base_video");
        if ("source_task".equals(mode)) {
            if (source.getProviderTaskId() == null || !source.getProviderTaskId().matches("[0-9]{1,32}")
                    || source.getCreateTime() == null
                    || source.getCreateTime().toInstant().isBefore(Instant.now().minus(Duration.ofDays(7)))
                    || !sameRoute(config, route)) {
                throw new ServiceException("按任务编号再生成需要同一上游账号近 7 天内的任务");
            }
            body.put("source_task_id", source.getProviderTaskId());
        } else if ("base_video".equals(mode)) {
            if (original.getPrompt() == null || original.getPrompt().isBlank())
                throw new ServiceException("该源任务未保留原始提示词，请使用新生成的 H3 768P 视频");
            String url = mediaUrls.toFullUrl(source.getOssUrl());
            if (url == null || !url.startsWith("https://") || Boolean.FALSE.equals(
                    MinimaxH3VideoRequestBuilder.resolveGenerateAudio(original))) {
                throw new ServiceException("按源视频再生成需要带音轨的已保存 H3 768P 成片");
            }
            var originalConfig = new AiModelConfigVo();
            originalConfig.setProviderId(route.getLong("providerId"));
            originalConfig.setBaseUrl(route.getString("baseUrl"));
            ModelTaskRouteSnapshot.restore(source.getProviderRouteSnapshotJson(), originalConfig);
            MinimaxH3VideoRequestBuilder.sanitizePrompt(originalConfig, original);
            var originalBody = ModelConfiguredRequestBody.apply(originalConfig,
                    MinimaxH3VideoRequestBuilder.buildSubmissionBody(originalConfig, original), original);
            if (!(originalBody.get("content") instanceof List<?> inputs) || inputs.isEmpty())
                throw new ServiceException("未找到源任务的多模态输入");
            List<Object> content = new ArrayList<>(inputs);
            content.add(Map.of("type", "video_url", "video_url", Map.of("url", url), "role", "base_video"));
            body.put("content", content);
        } else {
            throw new ServiceException("MiniMax 视频再生成模式无效");
        }
        return new Prepared(body, seconds, inputSeconds, images);
    }

    private static boolean sourceIs768p(MediaVideoGenerateRequest source) {
        var options = source.getOptions() == null ? Map.of() : source.getOptions();
        return "768P".equalsIgnoreCase(String.valueOf(options.getOrDefault("resolution",
                options.getOrDefault("size", "768P"))));
    }

    private static boolean sameRoute(AiModelConfigVo config, JSONObject route) {
        return Objects.equals(config.getProviderId(), route.getLong("providerId"))
                && Objects.equals(config.getBaseUrl(), route.getString("baseUrl"))
                && Objects.equals(config.getDedicatedConnectionRevision(), route.getLong("dedicatedConnectionRevision"))
                && Objects.equals(config.getOfficialRelayCredentialId(), route.getLong("officialRelayCredentialId"));
    }

    private static Long sourceId(Object input) {
        try {
            long sourceId = Long.parseLong(String.valueOf(input));
            if (sourceId > 0) return sourceId;
        } catch (NumberFormatException ignored) { }
        throw new ServiceException("请选择源 H3 视频任务");
    }

    private record Prepared(Map<String, Object> body, int seconds, int inputSeconds, int images) { }
}
