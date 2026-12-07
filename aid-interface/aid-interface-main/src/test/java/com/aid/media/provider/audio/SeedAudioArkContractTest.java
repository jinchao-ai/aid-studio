package com.aid.media.provider.audio;

import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.dto.MediaAudioGenerateRequest;
import com.aid.media.service.VerifiedMediaMetadataService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SeedAudioArkContractTest {
    private final OfficialAudioContractRegistry registry = new OfficialAudioContractRegistry();

    @Test
    void catalogDefinesEightModesAndFivePrices() {
        var capabilities = registry.template(SeedAudioArkRequest.MODEL).path("capabilities");
        var prices = new java.util.HashSet<String>();
        for (var capability : capabilities) for (var binding : capability.path("bindings")) {
            assertEquals("/api/v3/contents/generations", binding.path("apiSuffix").asText());
            assertEquals(SeedAudioArkRequest.MODEL, binding.path("upstreamModel").asText());
            prices.add(binding.path("billingRule").path("skus").get(0).path("skuCode").asText());
            assertEquals("CNY", binding.path("billingRule").path("priceCurrency").asText());
        }
        assertEquals(8, capabilities.size());
        assertEquals(5, prices.size());
    }

    @Test
    void sendsOfficialRolesAndValidatesEveryMediaInput() {
        String audio = "https://assets.example.invalid/reference.wav";
        String video = "https://assets.example.invalid/source.mp4";
        var plan = prepare("av_reference", Map.of("prompt", "Match the pacing", "reference_audio", List.of(audio),
                "video_url", video, "include", List.of("video_url")));
        assertEquals(SeedAudioArkRequest.MODEL, plan.body().get("model"));
        assertEquals(List.of(
                Map.of("type", "text", "text", "Match the pacing"),
                Map.of("type", "audio_url", "role", "reference_audio", "audio_url", Map.of("url", audio)),
                Map.of("type", "video_url", "role", "reference_video", "video_url", Map.of("url", video))
        ), plan.body().get("content"));
        assertThrows(RuntimeException.class, () -> prepare("av_reference",
                Map.of("prompt", "Run", "reference_audio", java.util.Collections.nCopies(7, audio), "video_url", video)));
        assertThrows(RuntimeException.class, () -> prepare("av_reference",
                Map.of("prompt", "Run", "reference_audio", List.of(audio), "video_url", video, "reference_image", "extra")));
    }

    @Test
    void dubbingUsesTrustedSourceDurationAndChecksSubtitles() {
        String video = "https://assets.example.invalid/source.mp4";
        String subtitle = "https://assets.example.invalid/source.srt";
        var media = mock(VerifiedMediaMetadataService.class);
        var data = mock(VerifiedMediaMetadataService.Metadata.class);
        when(media.inspect(video, "video")).thenReturn(data);
        when(data.format()).thenReturn("mp4");
        when(data.width()).thenReturn(640);
        when(data.height()).thenReturn(360);
        when(data.fps()).thenReturn(BigDecimal.valueOf(24));
        when(data.durationSeconds()).thenReturn(new BigDecimal("4.250"));
        when(media.readTrustedBytes(eq(subtitle), anyInt()))
                .thenReturn("1\n00:00:00,050 --> 00:00:03,000\nGood morning\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var plan = prepare("subtitle_dubbing", Map.of("video_url", video, "dubbing_config",
                Map.of("target_language", "en", "custom_subtitle", subtitle), "include", List.of("video_url")));
        assertEquals(subtitle, ((JsonNode) plan.body().get("dubbing_config")).path("custom_subtitle").path("url").asText());
        assertEquals(new BigDecimal("4.250"), SeedAudioArkRequest.billing(plan, media, true).get("singleDuration"));
        when(media.readTrustedBytes(eq(subtitle), anyInt()))
                .thenReturn("1\n00:00:00,050 --> 00:00:05,000\nGood morning\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertThrows(RuntimeException.class, () -> SeedAudioArkRequest.billing(plan, media, true));
    }

    private OfficialAudioContractRegistry.Plan prepare(String operation, Map<String, Object> parameters) {
        AiModelConfigVo model = new AiModelConfigVo();
        model.setCapabilityJson("{\"officialAudioOperation\":\"seed-ark.post." + operation + "\"}");
        model.setModelCode(SeedAudioArkRequest.MODEL);
        model.setRealModelCode(SeedAudioArkRequest.MODEL);
        model.setProtocol(SeedAudioArkRequest.PROTOCOL);
        var request = new MediaAudioGenerateRequest();
        request.setOptions(parameters);
        return registry.prepare(SeedAudioArkRequest.VENDOR, model, request);
    }
}
