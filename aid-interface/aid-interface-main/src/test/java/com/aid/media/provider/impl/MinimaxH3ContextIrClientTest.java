package com.aid.media.provider.impl;

import com.aid.common.exception.ServiceException;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.dto.MediaTextGenerateRequest;
import com.aid.media.provider.TextOutputLimitResolver;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MinimaxH3ContextIrClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void acceptsNativeCharacterLimitsWithoutInventingAChatTokenWindow() {
        var config = new AiModelConfigVo();
        config.setProtocol(MinimaxH3ContextIrClient.PROTOCOL);
        config.setRealModelCode("MiniMax-H3-Image");
        var request = new MediaTextGenerateRequest();
        request.setPrompt("A blue lamp");
        TextOutputLimitResolver.normalize(request, config);
        assertEquals("A blue lamp", MinimaxH3ContextIrClient.buildBody(config, request).get("prompt"));
        request.setPrompt("x".repeat(32001));
        assertThrows(ServiceException.class, () -> MinimaxH3ContextIrClient.buildBody(config, request));
        config.setProtocol("openai-compatible-text");
        assertThrows(ServiceException.class, () -> TextOutputLimitResolver.normalize(request, config));
    }

    @Test
    void imageContextChargesOnlyEquivalentTextInput() throws Exception {
        var result = MinimaxH3ContextIrClient.imageResult(JSON.readTree("""
                {"revised_prompt":"A blue lamp","aspect_ratio":"3:2","usage":{"input_tokens":108}}
                """));
        assertEquals("A blue lamp", result.getDirectText());
        assertEquals("3:2", MinimaxH3ContextIrClient.suggestedAspectRatio(result.getRawResponse()));
        assertEquals("", MinimaxH3ContextIrClient.compactResultMetadata("{\"aspect_ratio\":\"300:1\"}"));
        assertEquals(108, result.getUsage().get("input_tokens"));
        assertEquals(0, result.getUsage().get("output_tokens"));
    }

    @Test
    void videoContextUsesTextResultAndBothTokenSides() throws Exception {
        var payload = JSON.readTree("""
                {"task":{"id":"1001","model":"MiniMax-H3","status":"succeeded","task_type":"h3_context_ir",
                "modality":"text","content":{"prompt":"A blue lamp rotates slowly"},"usage":{"prompt_tokens":20,"completion_tokens":50}}}
                """);
        var result = MinimaxH3ContextIrClient.videoResult(payload, "1001");
        assertEquals("SUCCEEDED", result.getStatus());
        assertEquals("A blue lamp rotates slowly", result.getResultText());
        assertEquals(50, result.getUsage().get("output_tokens"));
        assertFalse(MinimaxH3ContextIrClient.videoResult(payload, "1002").getTerminalConfirmed());
    }

    @Test
    void nativeVideoContextUsesFrameRolesAndAdaptiveRatio() {
        var config = new AiModelConfigVo();
        config.setRealModelCode("MiniMax-H3");
        var image = new MediaTextGenerateRequest.TextContentPart();
        image.setType("image");
        image.setUrl("https://media.example/cover.png");
        var message = new MediaTextGenerateRequest.TextMessageItem();
        message.setRole("user");
        message.setContent("A rotating lamp");
        message.setParts(List.of(image));
        var request = new MediaTextGenerateRequest();
        request.setMessages(List.of(message));
        request.setOptions(Map.of("duration", 4, "frameMode", "last"));
        var result = MinimaxH3ContextIrClient.buildBody(config, request);
        assertEquals("adaptive", result.get("ratio"));
        assertEquals("last_frame", ((Map<?, ?>)((List<?>) result.get("content")).get(1)).get("role"));
        request.setOptions(Map.of("duration", 3));
        assertThrows(ServiceException.class, () -> MinimaxH3ContextIrClient.buildBody(config, request));
    }
}
