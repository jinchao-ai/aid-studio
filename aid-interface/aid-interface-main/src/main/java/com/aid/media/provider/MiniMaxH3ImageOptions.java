package com.aid.media.provider;

import com.aid.common.exception.ServiceException;
import com.aid.media.dto.MediaImageGenerateRequest;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** MiniMax Images sizing and output options shared by the request and quote paths. */
public final class MiniMaxH3ImageOptions {
    public static final String DELIVERED_IMAGE_PIXELS = "miniMaxDeliveredImagePixels";

    private MiniMaxH3ImageOptions() {
    }

    public static boolean matches(String model) {
        return "MiniMax-H3-Image".equalsIgnoreCase(model);
    }

    public static Map<String, Object> resolve(MediaImageGenerateRequest request, int count, boolean edit) {
        String prompt = request == null || request.getPrompt() == null ? "" : request.getPrompt().strip();
        if (prompt.isEmpty() || prompt.codePointCount(0, prompt.length()) > 32000) {
            throw new ServiceException("MiniMax H3 Image 提示词须为 1 至 32000 个字符");
        }
        Map<String, Object> options = request.getOptions() == null ? Map.of() : request.getOptions();
        String size = option(options, "size", request.getSize());
        String area = option(options, "area", null);
        String ratio = option(options, "aspect_ratio", option(options, "aspectRatio", null));
        if (size != null && size.matches("(?i)[124]k")) {
            if (area != null && !area.equalsIgnoreCase(size)) throw new ServiceException("图片面积档位冲突");
            area = size;
            size = "auto";
        }
        size = size == null ? "auto" : size.trim().toLowerCase(Locale.ROOT).replace('*', 'x').replace('×', 'x');
        boolean auto = "auto".equals(size);
        if (!auto && (options.containsKey("aspect_ratio") || area != null)) {
            throw new ServiceException("指定宽高时不能再填写面积档位或宽高比");
        }
        if (auto && ratio != null && !"auto".equalsIgnoreCase(ratio)) validateRatio(ratio);
        if (auto && area != null) area = area.toUpperCase(Locale.ROOT);
        long pixels = outputPixels(size, area);

        boolean disablePrompt = Boolean.TRUE.equals(options.get("disable_prompt_enhanced"));
        if (disablePrompt && (edit || (auto && (ratio == null || "auto".equalsIgnoreCase(ratio))))) {
            throw new ServiceException(edit ? "图片编辑始终开启提示词增强" : "关闭提示词增强时请指定宽高或具体比例");
        }
        String outputFormat = option(options, "output_format", "jpeg").toLowerCase(Locale.ROOT);
        if ("jpg".equals(outputFormat)) outputFormat = "jpeg";
        if (!java.util.Set.of("jpeg", "png", "webp").contains(outputFormat)) {
            throw new ServiceException("MiniMax H3 Image 支持 JPEG、PNG 和 WebP");
        }
        String responseFormat = option(options, "response_format", "url");
        if (!java.util.Set.of("url", "b64_json").contains(responseFormat)
                || ("b64_json".equals(responseFormat) && pixels * count > ("png".equals(outputFormat) ? 20_000_000 : 80_000_000))) {
            throw new ServiceException("图片返回格式不支持或 Base64 总像素超限");
        }
        Object streamOption = options.get("stream");
        if (streamOption != null && !(streamOption instanceof Boolean)) {
            throw new ServiceException("图片流式选项须为布尔值");
        }
        boolean stream = Boolean.TRUE.equals(streamOption);
        if (stream && !"url".equals(responseFormat)) {
            throw new ServiceException("MiniMax H3 Image 流式响应仅支持 URL");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("size", size);
        if (auto && area != null) body.put("area", area);
        if (auto && ratio != null) body.put("aspect_ratio", ratio.toLowerCase(Locale.ROOT));
        body.put("output_format", outputFormat);
        body.put("response_format", responseFormat);
        if (stream) body.put("stream", true);
        if (disablePrompt) body.put("disable_prompt_enhanced", true);
        if (options.get("aigc_watermark") instanceof Boolean watermark) body.put("aigc_watermark", watermark);
        if (!"png".equals(outputFormat) && options.get("output_compression") instanceof Number compression) {
            if (compression.doubleValue() < 0 || compression.doubleValue() > 100
                    || compression.doubleValue() != compression.intValue()) {
                throw new ServiceException("图片压缩质量须为 0 至 100 的整数");
            }
            body.put("output_compression", compression.intValue());
        }
        return body;
    }

    public static long estimatedOutputPixels(Map<String, Object> resolved) {
        return outputPixels((String) resolved.get("size"), (String) resolved.get("area"));
    }

    /** 只有上游实际交付的宽高可决定优惠。未返回或无效的宽高不能充当结算依据。 */
    public static Long deliveredPixels(String size) {
        if (size == null || !size.matches("[1-9][0-9]{0,7}x[1-9][0-9]{0,7}")) return null;
        try {
            return outputPixels(size, null);
        } catch (ServiceException ex) {
            return null;
        }
    }

    private static long outputPixels(String size, String area) {
        if ("auto".equals(size)) {
            return switch (area == null ? "4K" : area) {
                case "1K" -> 1024L * 1024;
                case "2K" -> 2048L * 2048;
                case "4K" -> 4096L * 4096;
                default -> throw new ServiceException("图片面积档位须为 1K、2K 或 4K");
            };
        }
        int[] dimensions = pair(size, "x", 20_000_000);
        long pixels = (long) dimensions[0] * dimensions[1];
        if (pixels < 655_360 || pixels > 20_000_000) throw new ServiceException("图片像素须在 655360 至 20000000 之间");
        return pixels;
    }

    private static void validateRatio(String ratio) {
        pair(ratio, ":", 300);
    }

    private static int[] pair(String text, String separator, int limit) {
        String[] parts = text.split(separator, -1);
        try {
            if (parts.length != 2) throw new NumberFormatException();
            int a = Integer.parseInt(parts[0]);
            int b = Integer.parseInt(parts[1]);
            if (Math.min(a, b) < 1 || Math.max(a, b) > limit || Math.max(a, b) > 3L * Math.min(a, b)) {
                throw new NumberFormatException();
            }
            return new int[]{a, b};
        } catch (NumberFormatException invalid) {
            throw new ServiceException("图片尺寸或宽高比无效");
        }
    }

    private static String option(Map<String, Object> options, String key, String fallback) {
        Object value = options.get(key);
        return value instanceof String text && !text.isBlank() ? text.trim() : fallback;
    }
}
