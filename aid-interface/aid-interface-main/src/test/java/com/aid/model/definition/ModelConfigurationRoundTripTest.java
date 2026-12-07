package com.aid.model.definition;

import com.aid.aid.domain.AidAiModel;
import com.aid.aid.domain.model.ModelCapabilityDefinition;
import com.aid.aid.domain.model.ModelProtocolBinding;
import com.aid.common.aid.json.config.JacksonConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ModelConfigurationRoundTripTest {
    private static final ObjectMapper MAPPER = serviceMapper();

    private static ObjectMapper serviceMapper() {
        var builder = Jackson2ObjectMapperBuilder.json();
        new JacksonConfig().customizer().customize(builder);
        return builder.build();
    }

    @Test
    void preservesUnchangedLegacyPayload() {
        var current = model();
        var request = model();
        request.setBillingMultiplier(new BigDecimal("1.0000"));
        assertTrue(ModelDefinitionService.matchesEditableSnapshot(request, current, MAPPER));
    }

    @Test
    void rejectsStaleVersionOrModifiedSettingsAsAnUnchangedSave() {
        var current = model();
        var request = model();
        request.setConfigVersion(8L);
        assertFalse(ModelDefinitionService.matchesEditableSnapshot(request, current, MAPPER));
        request.setConfigVersion(current.getConfigVersion());
        request.setBillingRuleJson("{\"meterType\":\"PER_SECOND\",\"pricePerSecond\":0.09}");
        assertFalse(ModelDefinitionService.matchesEditableSnapshot(request, current, MAPPER));
    }

    @Test
    void comparesProtocolConfigurationAndPreservesNumericEquivalence() {
        var current = model();
        var request = model();
        current.setCapabilities(List.of(capability(1L)));
        request.setCapabilities(List.of(capability(1)));
        assertTrue(ModelDefinitionService.matchesEditableSnapshot(request, current, MAPPER));
        request.setCapabilities(List.of(capability(2)));
        assertFalse(ModelDefinitionService.matchesEditableSnapshot(request, current, MAPPER));
    }

    @Test
    void acceptsDecimalsSerializedAsStringsByTheManagementApi() throws Exception {
        var current = model();
        current.setCapabilities(List.of(capability(new BigDecimal("0.10000000000000001"))));
        var request = MAPPER.readValue(MAPPER.writeValueAsBytes(current), AidAiModel.class);
        assertTrue(ModelDefinitionService.matchesEditableSnapshot(request, current, MAPPER));
        request.setCapabilities(List.of(capability(new BigDecimal("0.1"))));
        assertFalse(ModelDefinitionService.matchesEditableSnapshot(request, current, MAPPER));
    }

    private static AidAiModel model() {
        var model = new AidAiModel();
        model.setId(1L);
        model.setConfigVersion(9L);
        model.setModelCode("legacy-video");
        model.setBillingMultiplier(BigDecimal.ONE);
        model.setBillingRuleJson("{\"meterType\":\"PER_SECOND\",\"pricePerSecond\":0.01}");
        return model;
    }

    private static ModelCapabilityDefinition capability(Number maxVideos) {
        var binding = new ModelProtocolBinding();
        binding.setCapability(Map.of("maxReferenceVideos", maxVideos));
        var cap = new ModelCapabilityDefinition();
        cap.setBindings(List.of(binding));
        return cap;
    }
}
