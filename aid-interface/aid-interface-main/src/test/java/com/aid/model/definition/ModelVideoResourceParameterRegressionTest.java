package com.aid.model.definition;

import com.aid.aid.domain.model.ModelCapabilityDefinition;
import com.aid.aid.domain.model.ModelProtocolBinding;
import com.aid.common.exception.ServiceException;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.dto.MediaVideoGenerateRequest;
import com.aid.media.dto.ReferenceVideoInput;
import com.aid.media.service.VerifiedMediaMetadataService;
import com.alibaba.fastjson2.JSON;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelVideoResourceParameterRegressionTest {
    private static final long FIVE_GIB = 5L * 1024 * 1024 * 1024;

    @Test
    void acceptsStoredVideoResourceIdsWithoutRewritingDefinition() {
        var definition = legacyDefinition();
        var field = definition.getParameters().get(0);
        var binding = new ModelProtocolBinding();
        binding.setCode("video-route");
        binding.setCapability(Map.of("referenceVideoFormats", List.of("mp4")));
        definition.setBindings(List.of(binding));

        assertDoesNotThrow(() -> ModelParameterValidator.validateDefinition(definition));
        var effective = ModelEffectiveParameterConstraints.resolve(definition, binding);
        assertDoesNotThrow(() -> ModelParameterValidator.validateDefinition(effective));
        assertEquals(List.of("mp4"), effective.getParameters().get(0).getFormats());
        assertEquals(List.of("mp4", "mov", "mkv", "webm"), field.getFormats());
        assertEquals(FIVE_GIB, field.getMaxFileSizeBytes());
        assertNull(field.getMaterialRole());
    }

    @Test
    void rejectsInvalidLimitsAndUnknownMaterialFields() {
        var definition = legacyDefinition();
        var field = definition.getParameters().get(0);
        field.setMaxFileSizeBytes(0L);
        assertThrows(ServiceException.class, () -> ModelParameterValidator.validateDefinition(definition));
        field.setMaxFileSizeBytes(FIVE_GIB);
        field.setName("arbitraryNumbers");
        assertThrows(ServiceException.class, () -> ModelParameterValidator.validateDefinition(definition));
    }

    @Test
    void checksTheActualResolvedVideoFormatAndByteLimit() {
        var model = new AiModelConfigVo();
        model.setResolvedDefinition(legacyDefinition());
        var request = new MediaVideoGenerateRequest();
        String url = "https://example.com/clip.mp4";
        var source = new ReferenceVideoInput(1L, url, null, null, null, null, null, null);
        request.setResolvedReferenceVideos(List.of(source));
        var metadata = mock(VerifiedMediaMetadataService.class);
        var media = mock(VerifiedMediaMetadataService.Metadata.class);
        when(metadata.inspect(url, "video")).thenReturn(media);

        when(media.format()).thenReturn("mp4");
        when(media.sizeBytes()).thenReturn(FIVE_GIB);
        assertDoesNotThrow(() -> ModelMaterialValidator.validate(model, request, metadata));
        when(media.sizeBytes()).thenReturn(FIVE_GIB + 1);
        assertThrows(ServiceException.class, () -> ModelMaterialValidator.validate(model, request, metadata));
        when(media.format()).thenReturn("avi");
        when(media.sizeBytes()).thenReturn(FIVE_GIB);
        assertThrows(ServiceException.class, () -> ModelMaterialValidator.validate(model, request, metadata));
        verify(metadata, times(3)).inspect(url, "video");
    }

    @Test
    void usesTrustedMetadataForLargeVideoWithoutDownloadingAgain() {
        var model = new AiModelConfigVo();
        model.setResolvedDefinition(legacyDefinition());
        var request = new MediaVideoGenerateRequest();
        String url = "https://example.com/video.mp4";
        var metadata = mock(VerifiedMediaMetadataService.class);
        request.setResolvedReferenceVideos(List.of(
                new ReferenceVideoInput(1L, url, 3000L, FIVE_GIB, null, null, null, "mp4")));
        assertDoesNotThrow(() -> ModelMaterialValidator.validate(model, request, metadata));
        request.setResolvedReferenceVideos(List.of(
                new ReferenceVideoInput(1L, url, 3000L, FIVE_GIB + 1, null, null, null, "mp4")));
        assertThrows(ServiceException.class, () -> ModelMaterialValidator.validate(model, request, metadata));
        verifyNoInteractions(metadata);
    }

    private static ModelCapabilityDefinition legacyDefinition() {
        return JSON.parseObject("""
                {"code":"video_enhance","parameters":[
                  {"name":"referenceVideoRecordIds","label":"源视频","type":"array","required":true,
                   "minimum":1,"maximum":1,"items":{"name":"resourceId","type":"integer"},
                   "formats":["mp4","mov","mkv","webm"],"maxFileSizeBytes":5368709120}
                ],"rules":[]}
                """, ModelCapabilityDefinition.class);
    }
}
