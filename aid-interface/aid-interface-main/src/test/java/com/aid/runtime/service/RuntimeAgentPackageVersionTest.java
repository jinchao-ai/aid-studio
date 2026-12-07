package com.aid.runtime.service;

import com.aid.runtime.dto.RuntimeAgentRequests;
import com.aid.runtime.domain.AidRuntimeAgentVersion;
import com.aid.runtime.legacy.dto.LegacyRuntimeAgentRequests;
import jakarta.validation.Validation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeAgentPackageVersionTest
{
    private static final String LEGACY_CODE = "community-universal-skill-authoring-v1";

    @Test
    void newRequestsUseChineseVersionGuidance()
    {
        try (var factory = Validation.buildDefaultValidatorFactory())
        {
            var validator = factory.getValidator();
            var draft = new RuntimeAgentRequests.DraftPayload();
            draft.setPackageVersionCode(LEGACY_CODE);
            var violation = validator.validateProperty(draft, "packageVersionCode").iterator().next();
            assertEquals(RuntimeAgentRequests.PACKAGE_VERSION_FORMAT_MESSAGE, violation.getMessage());
            draft.setPackageVersionCode("3.0.1-" + LEGACY_CODE);
            assertTrue(validator.validateProperty(draft, "packageVersionCode").isEmpty());

            var publish = new RuntimeAgentRequests.Publish();
            publish.setVersionCode("not-a-version");
            var legacyPublish = new LegacyRuntimeAgentRequests.Publish();
            legacyPublish.setVersionCode("not-a-version");
            assertEquals(violation.getMessage(),
                    validator.validateProperty(publish, "versionCode").iterator().next().getMessage());
            assertEquals(violation.getMessage(),
                    validator.validateProperty(legacyPublish, "versionCode").iterator().next().getMessage());
        }
    }

    @Test
    void compatibilityIsLimitedToKnownFrozenCommunityPackages()
    {
        var version = new AidRuntimeAgentVersion();
        version.setVersionCode(LEGACY_CODE);
        version.setCreateBy("community-starter");
        version.setPublishStatus("FROZEN");
        assertTrue(RuntimeAgentAdminService.isLegacyCommunityPackage(version, LEGACY_CODE));
        assertFalse(RuntimeAgentAdminService.isLegacyCommunityPackage(version, "community-universal-model-options-v1"));
        assertFalse(RuntimeAgentAdminService.isLegacyCommunityPackage(version, null));
        version.setPublishStatus("PRIVATE");
        assertFalse(RuntimeAgentAdminService.isLegacyCommunityPackage(version, LEGACY_CODE));
        version.setPublishStatus("FROZEN");
        version.setCreateBy("admin");
        assertFalse(RuntimeAgentAdminService.isLegacyCommunityPackage(version, LEGACY_CODE));
    }
}
