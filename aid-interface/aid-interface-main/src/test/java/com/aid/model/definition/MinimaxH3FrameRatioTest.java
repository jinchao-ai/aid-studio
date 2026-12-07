package com.aid.model.definition;

import com.aid.aid.domain.model.ModelCapabilityDefinition;
import com.aid.aid.domain.model.ModelParameter;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.constants.MinimaxH3Constants;
import com.aid.media.dto.MediaVideoGenerateRequest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MinimaxH3FrameRatioTest {
    @ParameterizedTest
    @CsvSource({
        "image_to_video, FOLLOW_INPUT, adaptive",
        "last_frame_to_video, FOLLOW_INPUT, adaptive",
        "start_end_to_video, FOLLOW_INPUT, adaptive",
        "text_to_video, EXPLICIT, 16:9",
        "reference_to_video, EXPLICIT, 16:9"
    })
    void validatesFramesWithAdaptiveRatioAndPreservesExplicitRatios(
            String capability, String ratioMode, String expected) {
        var config = new AiModelConfigVo();
        config.setProtocol(MinimaxH3Constants.PROTOCOL_VIDEO);
        config.setModelCode(MinimaxH3Constants.REAL_MODEL_CODE);
        config.setModelType("video");
        config.setCapabilityCode(capability);
        config.setSupportsAspectRatio(true);
        config.setCapabilityJson("""
                {"videoAspectRatioMode":"%s","aspectRatioOptions":["%s"],"defaultAspectRatio":"%s"}
                """.formatted(ratioMode, expected, expected));

        var ratio = new ModelParameter();
        ratio.setName("aspectRatio");
        ratio.setType("string");
        ratio.setChoices(List.of(expected));
        var definition = new ModelCapabilityDefinition();
        definition.setParameters(List.of(ratio));
        config.setResolvedDefinition(definition);

        var request = new MediaVideoGenerateRequest();
        request.setAspectRatio("16:9");
        if ("adaptive".equals(expected)) {
            request.setOptions(Map.of("aspect_ratio", "16:9", "resolution", "768P"));
        }

        new ModelInvocationResolver(null, null).normalize(config, request);

        assertEquals(expected, request.getAspectRatio());
        if ("adaptive".equals(expected)) {
            assertEquals(Map.of("resolution", "768P"), request.getOptions());
        }
    }
}
