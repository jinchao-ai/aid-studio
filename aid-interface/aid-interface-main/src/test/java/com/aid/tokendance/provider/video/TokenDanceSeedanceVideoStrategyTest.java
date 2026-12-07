package com.aid.tokendance.provider.video;

import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.dto.MediaVideoGenerateRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TokenDanceSeedanceVideoStrategyTest {

    @Test
    void preservesFractionalPromptTimestampsWithAnOldModelConfiguration() {
        AiModelConfigVo config = new AiModelConfigVo();
        config.setModelCode("seedance-test");
        config.setRealModelCode("doubao-seedance-2-5-260628");
        config.setCapabilityJson("{\"timestampIntegerOnly\":true}");

        MediaVideoGenerateRequest request = new MediaVideoGenerateRequest();
        request.setPrompt("第 1.5 秒开始推近镜头，2.25s 切换场景");
        request.setDurationSeconds(5);
        request.setAspectRatio("16:9");

        JsonNode body = new ObjectMapper().valueToTree(new TokenDanceSeedanceVideoStrategy().buildBody(config, request));
        assertEquals("第 1.5 秒开始推近镜头，2.25s 切换场景", body.path("content").get(0).path("text").asText());
        assertEquals(5, body.path("duration").asInt());
    }
}
