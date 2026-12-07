package com.aid.media.provider;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MiniMaxH3ImageStreamTest {
    @Test
    void restoresImageOrderAndSettlesOnlyOnCompleted() throws Exception {
        String sse = """
                data: {"type":"image_edit.partial_succeeded","image_index":2,"url":"https://media.example/2","size":"4096x4096"}

                data: {"type":"image_edit.partial_failed","image_index":1,"code":"1027"}

                data: {"type":"image_edit.partial_succeeded","image_index":0,"url":"https://media.example/0","size":"4096x4096"}

                data: {"type":"image_edit.completed","usage":{"generated_images":2,"input_tokens":6,"output_tokens":8}}

                """;
        var result = new ObjectMapper().readTree(MiniMaxH3ImageStream.read(bytes(sse), 3, true));
        assertEquals("https://media.example/0", result.path("data").get(0).path("url").asText());
        assertEquals("https://media.example/2", result.path("data").get(1).path("url").asText());
        assertEquals(8, result.path("usage").path("output_tokens").asInt());
    }

    @Test
    void interruptedImageStreamCannotBecomeSuccess() {
        String sse = """
                data: {"type":"image_generation.partial_succeeded","image_index":0,"url":"https://media.example/0"}

                """;
        assertThrows(IOException.class, () -> MiniMaxH3ImageStream.read(bytes(sse), 1, false));
    }

    @Test
    void retainsOfficialTerminalError() throws Exception {
        var result = new ObjectMapper().readTree(MiniMaxH3ImageStream.read(bytes("""
                data: {"type":"error","error":{"http_code":"422","message":"Moderation failed (1027)"}}
                """), 1, false));
        assertEquals("422", result.path("error").path("http_code").asText());
    }

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
