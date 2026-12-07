package com.aid.model.definition;

import com.aid.aid.domain.model.ModelParameter;
import com.aid.common.exception.ServiceException;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.dto.MediaVideoGenerateRequest;
import com.aid.media.dto.ReferenceVideoInput;
import com.aid.media.service.VerifiedMediaMetadataService;
import com.alibaba.fastjson2.JSON;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 可配置素材限制使用共用元数据校验器，不能依赖扩展名或客户端声明的时长。 */
public final class ModelMaterialValidator {
    private ModelMaterialValidator() { }

    static String materialRole(ModelParameter field) {
        if (field.getMaterialRole() != null) return field.getMaterialRole();
        // Older definitions use the canvas video resource ID field without an explicit role.
        if ("referenceVideoRecordIds".equals(field.getName()) && "array".equals(field.getType())
                && field.getItems() != null && "integer".equals(field.getItems().getType())) {
            return "reference_video";
        }
        return null;
    }

    public static void validate(AiModelConfigVo model, Object request, VerifiedMediaMetadataService metadata) {
        if (model == null || model.getResolvedDefinition() == null) return;
        Map<String, Object> parameters = JSON.parseObject(JSON.toJSONString(request));
        Map<String, ReferenceVideoInput> resolvedVideos = Map.of();
        if (request instanceof MediaVideoGenerateRequest video && video.getResolvedReferenceVideos() != null) {
            resolvedVideos = new LinkedHashMap<>();
            for (ReferenceVideoInput item : video.getResolvedReferenceVideos()) {
                resolvedVideos.put(item.getVideoUrl(), item);
            }
            parameters.put("referenceVideoRecordIds", List.copyOf(resolvedVideos.keySet()));
        }
        walk(model.getResolvedDefinition().getParameters(), parameters, metadata, resolvedVideos);
        if (!(request instanceof MediaVideoGenerateRequest) && ModelMaterialStatistics.required(model.getResolvedDefinition())) {
            parameters.put("materials", ModelMaterialStatistics.fromDeclaredRequest(model.getResolvedDefinition(), request, metadata));
            ModelParameterValidator.normalize(model.getResolvedDefinition(), parameters);
        }
    }

    private static void walk(List<ModelParameter> fields, Map<?, ?> values, VerifiedMediaMetadataService metadata,
            Map<String, ReferenceVideoInput> resolvedVideos) {
        if (fields == null) return;
        for (var field : fields) {
            Object value = values.get(field.getName());
            if (value == null) continue;
            String role = materialRole(field);
            boolean hasFormats = field.getFormats() != null && !field.getFormats().isEmpty();
            boolean hasSizeLimit = field.getMaxFileSizeMb() != null || field.getMaxFileSizeBytes() != null;
            boolean hasDurationLimit = field.getMinDurationSeconds() != null || field.getMaxDurationSeconds() != null
                    || field.getMaxTotalDurationSeconds() != null;
            if (role != null && (hasFormats || hasSizeLimit || hasDurationLimit || field.getClipDurationSeconds() != null)) {
                Set<String> urls = new LinkedHashSet<>(); collect(urls, value);
                if (urls.isEmpty() && !(value instanceof List<?> list && list.isEmpty())) fail(field, "无法解析素材地址");
                String type = "reference_video".equals(role) ? "video" : "reference_audio".equals(role) ? "audio" : "image";
                BigDecimal total = BigDecimal.ZERO;
                for (String url : urls) {
                    ReferenceVideoInput video = "video".equals(type) ? resolvedVideos.get(url) : null;
                    var inspected = hasKnownValues(video, hasFormats, hasSizeLimit, hasDurationLimit)
                            ? null : metadata.inspect(url, type);
                    String format = inspected == null ? video.getFormat() : inspected.format();
                    Long bytes = inspected == null ? video.getFileSizeBytes() : Long.valueOf(inspected.sizeBytes());
                    if (hasFormats && field.getFormats().stream().noneMatch(allowed -> equivalent(allowed, format))) fail(field, "素材格式不支持");
                    if (field.getMaxFileSizeMb() != null && BigDecimal.valueOf(bytes).compareTo(field.getMaxFileSizeMb().multiply(BigDecimal.valueOf(1048576))) > 0) fail(field, "素材文件过大");
                    if (field.getMaxFileSizeBytes() != null && bytes > field.getMaxFileSizeBytes()) fail(field, "素材文件过大");
                    if (hasDurationLimit) {
                        BigDecimal seconds = inspected == null
                                ? BigDecimal.valueOf(video.getDurationMs()).movePointLeft(3) : inspected.durationSeconds();
                        if (seconds == null) fail(field, "素材缺少可信时长");
                        if (field.getMinDurationSeconds() != null && seconds.compareTo(field.getMinDurationSeconds()) < 0) fail(field, "素材时长过短");
                        BigDecimal counted = field.getClipDurationSeconds() == null ? seconds : seconds.min(field.getClipDurationSeconds());
                        if (field.getMaxDurationSeconds() != null && counted.compareTo(field.getMaxDurationSeconds()) > 0) fail(field, "素材时长过长");
                        total = total.add(counted);
                    }
                }
                if (field.getMaxTotalDurationSeconds() != null && total.compareTo(field.getMaxTotalDurationSeconds()) > 0) fail(field, "素材总时长超过上限");
            }
            if (value instanceof Map<?, ?> nested) walk(field.getProperties(), nested, metadata, resolvedVideos);
            if (value instanceof List<?> list && field.getItems() != null) for (Object item : list) {
                if (item != null) walk(List.of(field.getItems()), Map.of(field.getItems().getName(), item), metadata, resolvedVideos);
            }
        }
    }

    private static boolean hasKnownValues(ReferenceVideoInput video, boolean format, boolean size, boolean duration) {
        return video != null
                && (!format || video.getFormat() != null && !video.getFormat().isBlank())
                && (!size || video.getFileSizeBytes() != null && video.getFileSizeBytes() > 0)
                && (!duration || video.getDurationMs() != null && video.getDurationMs() > 0);
    }

    static void collect(Set<String> urls, Object value) {
        if (value instanceof String text && !text.isBlank()) urls.add(text);
        else if (value instanceof List<?> list) list.forEach(item -> collect(urls, item));
        else if (value instanceof Map<?, ?> map) for (String key : List.of("url", "image_url", "imageUrl", "key_image", "keyImage", "video_url", "videoUrl", "sampleUrl")) {
            if (map.get(key) != null) { collect(urls, map.get(key)); break; }
        }
    }
    private static boolean equivalent(String configured, String actual) {
        return normalize(configured).equals(normalize(actual));
    }
    private static String normalize(String value) {
        String format = value == null ? "" : value.toLowerCase(Locale.ROOT);
        return "jpeg".equals(format) ? "jpg" : format;
    }
    private static void fail(ModelParameter field, String message) { throw new ServiceException((field.getLabel() == null ? field.getName() : field.getLabel()) + "：" + message); }
}
