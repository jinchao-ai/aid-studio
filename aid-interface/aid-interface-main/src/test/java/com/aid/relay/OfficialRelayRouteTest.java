package com.aid.relay;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aid.aid.domain.AidAiModel;
import com.aid.aid.domain.AidAiProvider;
import com.aid.aid.service.IAidAiProviderService;
import com.aid.compute.ComputeCredentialCodec;
import com.aid.common.exception.ServiceException;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.media.dto.MediaVideoGenerateRequest;
import com.aid.media.dto.ReferenceVideoInput;
import com.aid.model.definition.ModelDefinitionService;
import com.aid.model.definition.ModelTaskRouteSnapshot;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

class OfficialRelayRouteTest {
    @Test
    void forwardingConnectionUsesTheOriginalBindingAndItsLatestSku() throws Exception {
        String code = "example-official-v2";
        var owner = owner(19L, "example", "OFFICIAL");
        var relay = owner(73L, OfficialRelayService.CODE, "AGGREGATOR");
        var record = row(44L, 19L, code, code, "seedance-video", "/provider/video/tasks");
        var providers = mock(IAidAiProviderService.class);
        when(providers.getOne(any(), eq(false))).thenReturn(relay);
        var jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), eq(73L), eq(44L))).thenReturn(1);
        var credentialRow = mock(ResultSet.class);
        when(credentialRow.getLong("id")).thenReturn(202L);
        when(credentialRow.getLong("provider_id")).thenReturn(73L);
        when(credentialRow.getString("authorized_models")).thenReturn("[\"" + code + "\"]");
        when(credentialRow.getString("base_url")).thenReturn(OfficialRelayService.BASE_URL);
        when(credentialRow.getString("encrypted_key")).thenReturn("ciphertext");
        when(credentialRow.getTimestamp("synced_at")).thenReturn(Timestamp.from(Instant.EPOCH));
        when(credentialRow.getBoolean("is_valid")).thenReturn(true);
        when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<Object>>any(),
                eq(73L), eq(OfficialRelayService.BASE_URL))).thenAnswer(call -> {
            RowMapper<Object> mapper = call.getArgument(1);
            return List.of(mapper.mapRow(credentialRow, 0));
        });
        var codec = mock(ComputeCredentialCodec.class);
        when(codec.decrypt("visual_aid_official:73", "ciphertext")).thenReturn("relay-fixture-key");
        var service = new OfficialRelayService(jdbc, codec, providers, null,
                mock(org.springframework.transaction.PlatformTransactionManager.class), null);
        var config = model(code);
        config.setRealModelCode(code);
        config.setProtocol("seedance-video");
        config.setApiSuffix("/provider/video/tasks");
        config.setTaskQuerySuffix("/provider/video/task/%s");
        config.setAuthHeader("X-Api-Key");
        config.setAuthPrefix("");
        config.setBillingRuleJson("{\"meterType\":\"TOKEN\"}");
        config.setExtraBodyJson("{\"temperature\":0.4}");

        var connection = service.selectedConnection(record, owner);
        assertNotNull(connection);
        owner.setProviderName("Example");
        owner.setStatus("1");
        assertTrue(assertThrows(ServiceException.class, () -> service.selectedConnection(record, owner))
                .getMessage().contains("Example 官方厂商已关闭"));
        owner.setStatus("0");
        assertNotNull(service.selectedConnection(record, owner));
        connection.accept(config);
        assertEquals("/provider/video/tasks", config.getApiSuffix());
        assertEquals("/provider/video/task/%s", config.getTaskQuerySuffix());
        assertEquals("X-Api-Key", config.getAuthHeader());
        assertEquals("", config.getAuthPrefix());
        assertEquals("relay-fixture-key", config.getApiKey());
        assertEquals(OfficialRelayService.BASE_URL, config.getBaseUrl());
        assertEquals(code, config.getRealModelCode());
        assertEquals("{\"meterType\":\"TOKEN\"}", config.getBillingRuleJson());
        assertEquals("{\"temperature\":0.4}", config.getExtraBodyJson());

        config.setBillingRuleJson("{\"meterType\":\"PER_SECOND\"}");
        connection.accept(config);
        assertEquals("{\"meterType\":\"PER_SECOND\"}", config.getBillingRuleJson());
    }

    @Test
    void catalogMatchesExactOfficialIdentityAndNeverAnAggregate() {
        AidAiProvider provider = new AidAiProvider();
        provider.setId(19L);
        provider.setProviderCode("official-example");
        provider.setProviderCategory("OFFICIAL");
        provider.setDelFlag("0");
        AidAiModel model = new AidAiModel();
        model.setProviderId(19L);
        model.setModelCode("example-brand-model-v4");
        model.setRealModelCode("example-brand-model-v4");
        model.setDelFlag("0");
        model.setProtocol("openai-image");
        model.setApiSuffix("/v1/images/generations");

        var entry = OfficialRelayDirectory.resolve(model, provider);
        assertNotNull(entry);
        assertEquals("example-brand-model-v4", entry.upstream());
        provider.setProviderCategory("AGGREGATOR");
        assertNull(OfficialRelayDirectory.resolve(model, provider));
        provider.setProviderCategory("OFFICIAL");
        model.setRealModelCode("Example-brand-model-v4");
        assertNull(OfficialRelayDirectory.resolve(model, provider));
    }

    @Test
    void h3MaxUsesItsConfiguredNativeProtocolAsAnOwnedModel() {
        var owner = new AidAiProvider();
        owner.setId(19L);
        owner.setProviderCategory("AGGREGATOR");
        owner.setProviderCode(OfficialRelayService.CODE);
        owner.setDelFlag("0");
        var model = new AidAiModel();
        model.setProviderId(19L);
        model.setModelCode("minimax-h3-max-official");
        model.setRealModelCode("MiniMax-H3-Max");
        model.setDelFlag("0");
        model.setProtocol("minimax-h3-video");
        model.setApiSuffix("/v2/video_generation");

        var entry = OfficialRelayDirectory.resolve(model, owner);
        assertNotNull(entry);
        assertEquals("OWN", entry.kind());
        assertEquals("MiniMax-H3-Max", entry.upstream());
        assertFalse(entry.showWithoutRecord());
        owner.setProviderCode("minimax_h3");
        owner.setProviderCategory("OFFICIAL");
        assertNull(OfficialRelayDirectory.resolve(model, owner));
    }

    @Test
    void snapshotsKeepRelayRevisionAndNeverStoreTheKey() {
        AiModelConfigVo config = model("doubao-seedance-2-0-260128");
        config.setProtocol("seedance-video");
        config.setApiKey("synthetic-test-key-with-no-remote-access");
        config.setApiSuffix("/api/v3/contents/generations/tasks");
        config.setTaskQuerySuffix("/api/v3/contents/generations/tasks/%s");
        String snapshot = ModelTaskRouteSnapshot.capture(config);
        assertFalse(snapshot.contains(config.getApiKey()));
        assertFalse(snapshot.contains("apiKey"));
        AiModelConfigVo credentials = new AiModelConfigVo();
        credentials.setProviderId(19L);
        credentials.setBaseUrl(OfficialRelayService.BASE_URL);
        credentials.setApiKey("server-side-versioned-credential");
        AiModelConfigVo restored = ModelTaskRouteSnapshot.restore(snapshot, credentials);
        assertEquals(202L, restored.getOfficialRelayCredentialId());
        assertEquals("/api/v3/contents/generations/tasks", restored.getApiSuffix());
        assertEquals("/api/v3/contents/generations/tasks/%s", restored.getTaskQuerySuffix());
        assertEquals("seedance-video", restored.getProtocol());
        assertEquals("server-side-versioned-credential", restored.getApiKey());
    }

    @Test
    void independentModelsGeneratePayloadFromVerifiedInputAndKeepOptionsLocal() {
        AiModelConfigVo h3 = model("MiniMax-H3");
        h3.setRealModelCode("MiniMax-H3");
        h3.setCapabilityCode("image_to_video");
        MediaVideoGenerateRequest video = new MediaVideoGenerateRequest();
        video.setDurationSeconds(1);
        video.setAspectRatio("16:9");
        video.setPrompt("A cube rotating slowly");
        video.setOptions(Map.of("resolution", "768P", "sbzVideoGenCtx", "only-for-local-writeback"));
        video.setImageUrl("https://example.com/image.png");
        Map<String, Object> payload = OfficialRelayVideoClient.buildPayload(h3, video);
        assertEquals("1", payload.get("seconds"));
        assertEquals("1360x768", payload.get("size"));
        assertFalse(payload.toString().contains("sbzVideoGenCtx"));
        assertTrue(payload.toString().contains("first_frame"));
        assertTrue(payload.toString().contains("https://example.com/image.png"));

        AiModelConfigVo hd = model("auto-hd");
        hd.setRealModelCode("auto-hd");
        video.setOptions(Map.of("targetResolution", "2K"));
        assertThrows(ServiceException.class, () -> OfficialRelayVideoClient.buildPayload(hd, video));
        var input = new ReferenceVideoInput(100L, "https://example.com/source.mp4?signature=example",
                5055L, 2000L, 960, 540, BigDecimal.valueOf(24), "mp4");
        video.setResolvedReferenceVideos(List.of(input));
        Map<String, Object> hdPayload = OfficialRelayVideoClient.buildPayload(hd, video);
        assertEquals("2560x1440", hdPayload.get("size"));
        assertEquals(input.getVideoUrl(), hdPayload.get("video_url"));
        video.setOptions(Map.of("targetResolution", "8K"));
        assertThrows(ServiceException.class, () -> OfficialRelayVideoClient.buildPayload(hd, video));
    }

    @Test
    void monitoringIncludesAuthorizedSelectedModelsWithNativeProtocols() {
        var jdbc = mock(JdbcTemplate.class);
        var definitions = mock(ModelDefinitionService.class);
        var service = new OfficialRelayService(jdbc, null, null, null,
                mock(org.springframework.transaction.PlatformTransactionManager.class), definitions);
        var relay = owner(73L, OfficialRelayService.CODE, "AGGREGATOR");
        var official = owner(19L, "first-party", "OFFICIAL");
        var aggregate = owner(20L, "third-party", "AGGREGATOR");
        var forwarded = row(1L, 19L, "official-text", "official-text", "openai-compatible-text", "/chat/completions");
        var owned = row(2L, 73L, "visual-aid-official-auto-hd", "auto-hd", "official-relay-video", "/v1/videos");
        var nativeModel = row(3L, 19L, "native-model", "native-model", "vendor-protocol", "/generate");
        var other = row(4L, 20L, "other-text", "other-text", "openai-compatible-text", "/chat/completions");
        var noAccess = row(5L, 19L, "unauthorized", "unauthorized", "openai-compatible-text", "/chat/completions");
        var disabled = row(6L, 19L, "disabled", "disabled", "openai-compatible-text", "/chat/completions");
        disabled.setStatus("1");
        when(jdbc.queryForList(anyString(), eq(Long.class), eq(73L), eq(OfficialRelayService.BASE_URL), eq(73L), eq(73L)))
                .thenReturn(List.of(1L, 2L, 3L, 4L, 6L));

        var candidates = List.of(forwarded, owned, nativeModel, other, noAccess, disabled);
        var owners = Map.of(73L, relay, 19L, official, 20L, aggregate);
        assertEquals(Set.of(1L, 2L, 3L), service.activeMonitorModelIds(relay, candidates, owners));
        official.setStatus("1");
        assertEquals(Set.of(2L), service.activeMonitorModelIds(relay, candidates, owners));
        official.setStatus("0");
        assertEquals(Set.of(1L, 2L, 3L), service.activeMonitorModelIds(relay, candidates, owners));
        relay.setStatus("1");
        assertEquals(Set.of(), service.activeMonitorModelIds(relay, candidates, owners));
    }

    private static AidAiProvider owner(Long id, String code, String category) {
        var provider = new AidAiProvider();
        provider.setId(id);
        provider.setProviderCode(code);
        provider.setProviderCategory(category);
        provider.setStatus("0");
        provider.setDelFlag("0");
        return provider;
    }

    private static AidAiModel row(Long id, Long owner, String modelCode, String realName, String protocol, String path) {
        var model = new AidAiModel();
        model.setId(id);
        model.setProviderId(owner);
        model.setModelCode(modelCode);
        model.setRealModelCode(realName);
        model.setProtocol(protocol);
        model.setApiSuffix(path);
        model.setStatus("0");
        model.setDelFlag("0");
        return model;
    }

    @Test
    void reportsTheWrappedRelayFailureWithoutChangingTaskAcceptance() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        String inner = mapper.writeValueAsString(Map.of("error", Map.of(
                "code", "model_not_found", "message", "No available channel under group default")));
        String body = mapper.writeValueAsString(Map.of("message", inner));
        var failure = OfficialRelayVideoClient.relaySubmitFailure(400, body, "model");
        assertEquals("HTTP 400: model_not_found: No available channel under group default",
                failure.getSubmissionErrorMessage());
        assertEquals("PROVIDER_REQUEST_REJECTED", failure.getConfirmedFailureCode());

        String withTask = mapper.writeValueAsString(Map.of("message", inner, "task_id", "queued-example"));
        var retry = OfficialRelayVideoClient.relaySubmitFailure(400, withTask, "model");
        assertEquals("queued-example", retry.getProviderTaskId());
        assertNull(retry.getConfirmedFailureCode());
        assertEquals(failure.getSubmissionErrorMessage(), retry.getSubmissionErrorMessage());
    }

    @Test
    void deepSeekUsesBothConfiguredNativeEndpoints() throws Exception {
        var addresses = new java.util.ArrayList<String>();
        var bodies = new java.util.ArrayList<String>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/", exchange -> {
            addresses.add(exchange.getRequestURI().getPath());
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            byte[] body = "{\"id\":\"fixture\",\"choices\":[{\"finish_reason\":\"stop\",\"text\":\"OK\",\"message\":{\"role\":\"assistant\",\"content\":\"OK\"}}]}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var config = model("catalog-flash");
            config.setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
            config.setApiKey("synthetic-test-key");
            config.setCapabilityJson("{\"contextWindowTokens\":4096,\"maxOutputTokens\":64}");
            config.setRealModelCode("catalog-flash");

            var request = new com.aid.media.dto.MediaTextGenerateRequest();
            request.setPrompt("prefix");
            request.setReasoningEnabled(false);
            request.setOptions(Map.of("max_tokens", 8));
            config.setProtocol("deepseek:chat-completions");
            config.setApiSuffix("/v1/chat/completions");
            assertEquals("OK", new com.aid.media.provider.impl.DeepSeekTextProviderClient().chatSync(config, request).getDirectText());

            config.setProtocol("deepseek:fim");
            config.setApiSuffix("/v1/beta/completions");
            request.setOptions(Map.of("max_tokens", 8, "suffix", "."));
            assertEquals("OK", new com.aid.media.provider.impl.DeepSeekFimTextProviderClient().chatSync(config, request).getDirectText());
            assertEquals(List.of("/v1/chat/completions", "/v1/beta/completions"), addresses);
            assertEquals(List.of("catalog-flash", "catalog-flash"), bodies.stream()
                    .map(body -> com.alibaba.fastjson2.JSON.parseObject(body).getString("model")).toList());
            assertEquals(".", com.alibaba.fastjson2.JSON.parseObject(bodies.get(1)).getString("suffix"));
        } finally {
            server.stop(0);
        }
    }

    private static AiModelConfigVo model(String upstream) {
        AiModelConfigVo config = new AiModelConfigVo();
        config.setId(44L);
        config.setProviderId(19L);
        config.setModelCode("shared-model");
        config.setOfficialRelayCredentialId(202L);
        config.setOfficialRelayUpstream(upstream);
        config.setBaseUrl(OfficialRelayService.BASE_URL);
        return config;
    }
}
