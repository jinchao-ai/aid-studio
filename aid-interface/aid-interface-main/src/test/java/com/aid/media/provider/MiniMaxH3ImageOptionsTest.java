package com.aid.media.provider;

import com.aid.common.exception.ServiceException;
import com.aid.media.dto.MediaImageGenerateRequest;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MiniMaxH3ImageOptionsTest {
    @Test
    void keepsNativeAreaAndAspectRatio() {
        var request = request("2K", Map.of("aspectRatio", "21:9", "output_format", "jpg"));
        var wire = MiniMaxH3ImageOptions.resolve(request, 1, false);
        assertEquals("auto", wire.get("size"));
        assertEquals("2K", wire.get("area"));
        assertEquals("21:9", wire.get("aspect_ratio"));
        assertEquals("jpeg", wire.get("output_format"));
        assertEquals(2048L * 2048, MiniMaxH3ImageOptions.estimatedOutputPixels(wire));
    }

    @Test
    void preservesExactDimensionsWithCanvasDisplayRatio() {
        var wire = MiniMaxH3ImageOptions.resolve(request("1024x1024", Map.of("aspectRatio", "1:1")), 1, true);
        assertEquals("1024x1024", wire.get("size"));
        assertFalse(wire.containsKey("aspect_ratio"));
        assertFalse(wire.containsKey("area"));
    }

    @Test
    void rejectsUnsupportedCombinations() {
        assertThrows(ServiceException.class, () -> MiniMaxH3ImageOptions.resolve(
                request("1024x1024", Map.of("aspect_ratio", "auto")), 1, false));
        assertThrows(ServiceException.class, () -> MiniMaxH3ImageOptions.resolve(
                request("256x256", Map.of()), 1, false));
        assertThrows(ServiceException.class, () -> MiniMaxH3ImageOptions.resolve(
                request("auto", Map.of("disable_prompt_enhanced", true)), 1, false));
        assertThrows(ServiceException.class, () -> MiniMaxH3ImageOptions.resolve(
                request("1024x1024", Map.of("disable_prompt_enhanced", true)), 1, true));
        assertThrows(ServiceException.class, () -> MiniMaxH3ImageOptions.resolve(
                request("4K", Map.of("output_format", "png", "response_format", "b64_json")), 2, false));
    }

    private MediaImageGenerateRequest request(String size, Map<String, Object> options) {
        var request = new MediaImageGenerateRequest();
        request.setPrompt("A blue square");
        request.setSize(size);
        request.setOptions(options);
        return request;
    }

    @Test
    void nativeStreamOnlyAllowsUrlResponse() {
        assertEquals(true, MiniMaxH3ImageOptions.resolve(
                request("1024x1024", Map.of("stream", true)), 1, false).get("stream"));
        assertThrows(ServiceException.class, () -> MiniMaxH3ImageOptions.resolve(
                request("1024x1024", Map.of("stream", true, "response_format", "b64_json")), 1, false));
    }
}
