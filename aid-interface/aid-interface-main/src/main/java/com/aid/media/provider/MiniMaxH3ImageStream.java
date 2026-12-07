package com.aid.media.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.TreeMap;

/** Converts MiniMax's indexed image events into the same response contract as synchronous images. */
public final class MiniMaxH3ImageStream {
    private static final ObjectMapper JSON = new ObjectMapper();

    private MiniMaxH3ImageStream() { }

    public static String read(InputStream input, int expectedCount, boolean edit) throws IOException {
        String prefix = edit ? "image_edit." : "image_generation.";
        Map<Integer, JsonNode> success = new TreeMap<>();
        try (var lines = new BoundedResponseBody.Utf8LineReader(input, 1_048_576, 131_072)) {
            StringBuilder data = new StringBuilder();
            String line;
            do {
                line = lines.readLine();
                if (line != null && line.startsWith("data:")) {
                    if (!data.isEmpty()) data.append('\n');
                    data.append(line.substring(5).stripLeading());
                    if (data.length() > 131_072) throw incomplete();
                }
                if ((line == null || line.isEmpty()) && !data.isEmpty()) {
                    JsonNode event = JSON.readTree(data.toString());
                    data.setLength(0);
                    if (event == null || !event.isObject()) throw incomplete();
                    String type = event.path("type").asText();
                    if ("error".equals(type)) {
                        if (!success.isEmpty() || !event.path("error").isObject()) throw incomplete();
                        return event.toString();
                    }
                    if ((prefix + "partial_succeeded").equals(type)) {
                        int index = event.path("image_index").asInt(-1);
                        if (index < 0 || index >= expectedCount || event.path("url").asText("").isBlank()
                                || success.putIfAbsent(index, event) != null) throw incomplete();
                    }
                    if ((prefix + "completed").equals(type)) {
                        if (success.isEmpty() || event.path("usage").path("generated_images").asInt(-1) != success.size()) {
                            throw incomplete();
                        }
                        var normalized = JSON.createObjectNode();
                        normalized.set("usage", event.get("usage"));
                        normalized.set("request_id", event.get("request_id"));
                        var items = normalized.putArray("data");
                        success.values().forEach(items::add);
                        return normalized.toString();
                    }
                }
            } while (line != null);
        }
        throw incomplete();
    }

    private static IOException incomplete() {
        return new IOException("MiniMax 图片流未返回可信终态");
    }
}
