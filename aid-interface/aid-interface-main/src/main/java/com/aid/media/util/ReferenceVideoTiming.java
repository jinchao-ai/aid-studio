package com.aid.media.util;

import com.aid.media.dto.ReferenceVideoInput;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 将可信媒体元数据转换为生成请求使用的整秒参数，原始毫秒继续供素材校验。 */
public final class ReferenceVideoTiming {

    private ReferenceVideoTiming() {
    }

    /** 以毫秒保存原片时长，亚毫秒尾数不进位到下一秒。 */
    public static long toDurationMillis(BigDecimal seconds) {
        return Math.max(1L, seconds.movePointRight(3).setScale(0, RoundingMode.DOWN).longValueExact());
    }

    /** 兼容原来用小数秒保存的画布媒体元数据。 */
    public static Long readDurationMillis(Object millis, Object seconds) {
        Long storedMillis = positiveMillis(millis);
        if (storedMillis != null) return storedMillis;
        try {
            if (seconds != null) {
                BigDecimal value = new BigDecimal(seconds.toString());
                if (value.signum() > 0) return toDurationMillis(value);
            }
        } catch (IllegalArgumentException | ArithmeticException ignored) {
            // 缺失或损坏的元数据由媒体探测流程补齐。
        }
        return null;
    }

    private static Long positiveMillis(Object millis) {
        if (millis == null) return null;
        try {
            long value = new BigDecimal(millis.toString()).longValueExact();
            return value > 0 ? value : null;
        } catch (IllegalArgumentException | ArithmeticException ignored) {
            return null;
        }
    }

    public static int toWholeSeconds(long durationMs) {
        return Math.toIntExact(Math.max(1L, durationMs / 1000L));
    }

    public static void applyToOptions(Map<String, Object> options, List<ReferenceVideoInput> references) {
        for (String key : List.of("referenceVideoDurations", "videoDurations", "inputVideoDurations",
                "inputVideoSeconds", "referenceVideoSeconds", "videoSeconds")) {
            options.remove(key);
        }
        if (references.isEmpty()) {
            return;
        }

        List<Integer> seconds = new ArrayList<>(references.size());
        int totalSeconds = 0;
        for (ReferenceVideoInput reference : references) {
            Long durationMs = reference == null ? null : reference.getDurationMs();
            if (durationMs == null || durationMs <= 0) {
                return;
            }
            int wholeSeconds = toWholeSeconds(durationMs);
            seconds.add(wholeSeconds);
            totalSeconds = Math.addExact(totalSeconds, wholeSeconds);
        }
        options.put("referenceVideoDurations", List.copyOf(seconds));
        options.put("referenceVideoSeconds", totalSeconds);
        options.put("inputVideoSeconds", totalSeconds);
    }
}
