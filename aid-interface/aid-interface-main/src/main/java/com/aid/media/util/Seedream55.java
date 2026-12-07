package com.aid.media.util;

import com.aid.common.exception.ServiceException;
import com.aid.media.dto.MediaImageGenerateRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.commons.lang3.StringUtils;

/** Seedream 5.5 request values shared by request validation, billing and native dispatch. */
public final class Seedream55 {
    public static final String MODEL = "doubao-seedream-5-5-261028";
    public static final int MAX_LAYER_IMAGES = 100;
    public static final int DEFAULT_LAYER_IMAGES = 30;
    private static final String LAYERS = "image_layer_decomposition";
    private static final Set<String> SIZES = Set.of("1K", "1.5K", "2K");
    private static final Pattern DIMENSIONS = Pattern.compile("(\\d{1,5})[xX×*](\\d{1,5})");
    private static final List<String> RATIOS = List.of("1:1", "4:3", "3:4", "16:9", "9:16", "3:2", "2:3", "21:9");
    private static final Map<String, List<String>> PRESETS = Map.of(
            "1K", List.of("1024x1024", "1152x864", "864x1152", "1424x800", "800x1424", "1248x832", "832x1248", "1568x672"),
            "1.5K", List.of("1536x1536", "1792x1344", "1344x1792", "2048x1152", "1152x2048", "1872x1248", "1248x1872", "2352x1008"),
            "2K", List.of("2048x2048", "2368x1776", "1776x2368", "2816x1584", "1584x2816", "2496x1664", "1664x2496", "3136x1344"));

    private Seedream55() {
    }

    public static boolean matches(String modelCode) {
        return MODEL.equalsIgnoreCase(modelCode);
    }

    public static Map<String, Object> options(MediaImageGenerateRequest request) {
        return request.getOptions() == null ? Map.of() : request.getOptions();
    }

    public static int layerCount(MediaImageGenerateRequest request) {
        return request.getExpectedImageCount() == null ? DEFAULT_LAYER_IMAGES : request.getExpectedImageCount();
    }

    public static String outputFormat(MediaImageGenerateRequest request) {
        return option(request, "output_format", "png");
    }

    public static String background(MediaImageGenerateRequest request) {
        return option(request, "background", "auto");
    }

    public static boolean textRecognition(MediaImageGenerateRequest request) {
        return Boolean.TRUE.equals(options(request).get("textRecognition"));
    }

    public static String generationSize(MediaImageGenerateRequest request) {
        String size = option(request, "size", StringUtils.defaultIfBlank(request.getSize(), "2K"));
        if (SIZES.contains(size)) {
            String ratio = option(request, "aspect_ratio", option(request, "aspectRatio", ""));
            if (ratio.isEmpty()) return size;
            int index = RATIOS.indexOf(ratio);
            if (index < 0) throw new ServiceException("Seedream 5.5 不支持此画面比例");
            return PRESETS.get(size).get(index);
        }
        var dimensions = DIMENSIONS.matcher(size);
        if (dimensions.matches()) {
            long width = Long.parseLong(dimensions.group(1));
            long height = Long.parseLong(dimensions.group(2));
            long pixels = width * height;
            if (pixels >= 921600 && pixels <= 8294400 && width <= 16 * height && height <= 16 * width) {
                return width + "x" + height;
            }
        }
        throw new ServiceException("Seedream 5.5 尺寸需为 1K、1.5K、2K 或符合像素和比例范围的宽x高");
    }

    public static void validate(MediaImageGenerateRequest request) {
        Map<String, Object> options = options(request);
        if (!Set.of("png", "jpeg").contains(outputFormat(request))) {
            throw new ServiceException("Seedream 5.5 输出格式仅支持 PNG 或 JPEG");
        }
        if (options.containsKey("watermark") && !(options.get("watermark") instanceof Boolean)) {
            throw new ServiceException("水印开关必须为布尔值");
        }
        if (LAYERS.equals(request.getCapabilityCode())) {
            int count = layerCount(request);
            if (count < 2 || count > MAX_LAYER_IMAGES) {
                throw new ServiceException("Seedream 5.5 图层拆分最大输出张数须在 2 到 100 之间");
            }
            if (options.containsKey("textRecognition") && !(options.get("textRecognition") instanceof Boolean)) {
                throw new ServiceException("富文本 OCR 开关必须为布尔值");
            }
            return;
        }
        if (request.getExpectedImageCount() != null && request.getExpectedImageCount() != 1) {
            throw new ServiceException("Seedream 5.5 普通生图仅支持单张输出");
        }
        if (!Set.of("auto", "transparent", "opaque").contains(background(request))) {
            throw new ServiceException("Seedream 5.5 背景类型无效");
        }
        if ("jpeg".equals(outputFormat(request)) && "transparent".equals(background(request))) {
            throw new ServiceException("透明图片需要 PNG 输出格式");
        }
        generationSize(request);
    }

    private static String option(MediaImageGenerateRequest request, String name, String fallback) {
        Object value = options(request).get(name);
        return value == null ? fallback : value.toString().trim();
    }
}
