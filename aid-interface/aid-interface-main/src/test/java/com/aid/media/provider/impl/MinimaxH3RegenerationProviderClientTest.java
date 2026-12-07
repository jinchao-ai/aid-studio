package com.aid.media.provider.impl;

import com.aid.aid.domain.media.AidMediaTask;
import com.aid.aid.mapper.AidMediaTaskMapper;
import com.aid.common.aid.oss.util.MediaUrlResolver;
import com.aid.common.exception.ServiceException;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.dto.MediaVideoGenerateRequest;
import com.aid.media.util.MediaTaskPayloadSanitizer;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import java.util.Date;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MinimaxH3RegenerationProviderClientTest {
    private final AidMediaTaskMapper tasks = mock(AidMediaTaskMapper.class);
    private final MediaUrlResolver mediaUrls = mock(MediaUrlResolver.class);
    private final MinimaxH3RegenerationProviderClient client = new MinimaxH3RegenerationProviderClient(tasks, mediaUrls);
    private final AidMediaTask source = new AidMediaTask();
    private final AiModelConfigVo config = new AiModelConfigVo();

    @BeforeAll
    static void initializeMapperMetadata() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "h3-regeneration-test");
        assistant.setCurrentNamespace(AidMediaTaskMapper.class.getName());
        TableInfoHelper.initTableInfo(assistant, AidMediaTask.class);
    }

    @BeforeEach
    void configureSource() {
        config.setProviderId(9L);
        config.setBaseUrl("https://api.minimax.cn");
        config.setRealModelCode("MiniMax-H3");
        source.setProviderTaskId("90210");
        source.setCreateTime(new Date());
        source.setOssUrl("generated/h3.mp4");
        source.setProviderRouteSnapshotJson("""
                {"snapshotKind":"model-capability","providerId":9,"baseUrl":"https://api.minimax.cn",
                "modelCode":"MiniMax-H3","realModelCode":"MiniMax-H3","capabilityCode":"text_to_video",
                "capabilityJson":"{\\"videoScenario\\":\\"text_to_video\\"}","protocol":"minimax-h3-video"}
                """);
        source.setBillingSnapshotJson("""
                {"actualDurationSeconds":5,"actualInputVideoSeconds":0,"actualInputImageCount":0}
                """);
        source.setRequestJson("""
                {"prompt":"A blue lamp spins","aspectRatio":"16:9","durationSeconds":5,"options":{"resolution":"768P"}}
                """);
        when(mediaUrls.toFullUrl("generated/h3.mp4")).thenReturn("https://assets.example/h3.mp4");
        when(tasks.selectOne(any())).thenReturn(source);
    }

    @Test
    void sendsOwnedTaskIdAndAuthoritativeBillingQuantities() {
        var request = request("source_task");
        client.resolveSource(config, request);
        assertEquals("90210", request.getMiniMaxRegenerationBody().get("source_task_id"));
        assertEquals("2K", request.getMiniMaxRegenerationBody().get("resolution"));
        assertEquals(5, request.getDurationSeconds());
        assertEquals(0, request.getMiniMaxRegenerationInputSeconds());
        assertFalse(request.getMiniMaxRegenerationBody().containsKey("content"));
    }

    @Test
    void replaysOriginalPromptAndAppendsExactlyOneBaseVideo() {
        source.setRequestJson(MediaTaskPayloadSanitizer.compactTerminalRequest(
                "VIDEO", "SUCCEEDED", source.getRequestJson(), true));
        var request = request("base_video");
        client.resolveSource(config, request);
        assertEquals(List.of(
                        Map.of("type", "text", "text", "A blue lamp spins"),
                        Map.of("type", "video_url", "role", "base_video",
                               "video_url", Map.of("url", "https://assets.example/h3.mp4"))),
                request.getMiniMaxRegenerationBody().get("content"));
        assertFalse(request.getMiniMaxRegenerationBody().containsKey("source_task_id"));
    }

    @Test
    void rejectsUnavailableSourceAndCrossAccountTaskId() {
        config.setDedicatedConnectionRevision(11L);
        assertThrows(ServiceException.class, () -> client.resolveSource(config, request("source_task")));
        when(tasks.selectOne(any())).thenReturn(null);
        assertThrows(ServiceException.class, () -> client.resolveSource(config, request("base_video")));
    }

    private static MediaVideoGenerateRequest request(String mode) {
        var request = new MediaVideoGenerateRequest();
        request.setUserId(12L);
        request.setProjectId(19L);
        request.setOptions(Map.of("sourceTaskId", "7001", "regenerationMode", mode));
        return request;
    }
}
