package com.aid.canvas.publication.runtime;

import com.aid.common.exception.ServiceException;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CanvasPublicationContentSchemaTest
{
    @Test
    void preservesVideoCapabilityInPublishedNodeSettingsAndMetadata()
    {
        JSONObject parameters = JSONObject.of("capabilityCode", "image_to_video", "duration", 5);
        JSONObject options = JSONObject.of("capabilityCode", "image_to_video", "duration", 5);
        JSONObject node = JSONObject.of("nodeType", "VIDEO", "parameters", parameters,
                "metadata", JSONObject.of("studioData", JSONObject.of("generationOptions", options)));

        assertDoesNotThrow(() -> CanvasPublicationContentSchema.validate("NODE", node));
        assertEquals("image_to_video", parameters.getString("capabilityCode"));
        assertEquals("image_to_video", options.getString("capabilityCode"));
    }

    @Test
    void acceptsImageCapabilityInNodeSettingsAndRetrySnapshot()
    {
        JSONObject node = JSONObject.of("nodeType", "IMAGE",
                "parameters", JSONObject.of("capabilityCode", "text_to_image"),
                "metadata", JSONObject.of("studioData", JSONObject.of("canvasGenerationRetry",
                        JSONObject.of("generationOptions", JSONObject.of("capabilityCode", "text_to_image")))));

        assertDoesNotThrow(() -> CanvasPublicationContentSchema.validate("NODE", node));
    }

    @Test
    void stillAcceptsExistingParametersWithoutCapabilityCode()
    {
        JSONObject node = JSONObject.of("nodeType", "VIDEO", "parameters",
                JSONObject.of("duration", 5, "videoCapability", "image_to_video"));

        assertDoesNotThrow(() -> CanvasPublicationContentSchema.validate("NODE", node));
    }

    @Test
    void stillRejectsAnUnrecognizedGenerationParameter()
    {
        JSONObject node = JSONObject.of("nodeType", "IMAGE",
                "parameters", JSONObject.of("capabilityCode", "text_to_image", "extraField", "sample"));

        ServiceException error = assertThrows(ServiceException.class,
                () -> CanvasPublicationContentSchema.validate("NODE", node));

        assertEquals(400, error.getCode());
        assertEquals("content.parameters.extraField：尚不支持完整发布此字段", error.getMessage());
    }

    @Test
    void stillRejectsAnObjectInTheScalarCapabilityField()
    {
        JSONObject node = JSONObject.of("nodeType", "VIDEO",
                "parameters", JSONObject.of("capabilityCode", JSONObject.of("unexpected", "sample")));

        ServiceException error = assertThrows(ServiceException.class,
                () -> CanvasPublicationContentSchema.validate("NODE", node));

        assertEquals(400, error.getCode());
        assertEquals("content.parameters.capabilityCode：只允许明确的文本、数字或布尔值", error.getMessage());
    }
}
