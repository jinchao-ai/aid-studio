package com.aid.common.utils;

/** Chinese presentation of errors at API and task boundaries. Raw diagnostics stay with the caller. */
public final class UserFacingErrorMessage {
    public static final String INTEGER_TIMESTAMP_ONLY = "提示词时间戳须为整数秒";
    private static final String LEGACY_TIMESTAMP_ERROR = "timestamp instructions must use integer seconds";
    private static final String DEFAULT_MESSAGE = "操作失败，请稍后重试";

    private UserFacingErrorMessage() {
    }

    public static boolean isIntegerTimestampError(String message) {
        if (message == null) return false;
        String text = message.strip();
        return INTEGER_TIMESTAMP_ONLY.equals(text) || LEGACY_TIMESTAMP_ERROR.equalsIgnoreCase(text);
    }

    public static String localize(String message, String fallback) {
        if (isIntegerTimestampError(message)) return INTEGER_TIMESTAMP_ONLY;
        if (containsChinese(message)) return message;
        return containsChinese(fallback) ? fallback : DEFAULT_MESSAGE;
    }

    private static boolean containsChinese(String text) {
        return text != null && text.codePoints()
                .anyMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN);
    }
}
