package com.aid.relay;

import com.aid.aid.domain.AidAiModel;
import com.aid.aid.domain.AidAiProvider;
import com.aid.aid.domain.model.ModelCapabilityDefinition;
import com.aid.aid.service.IAidAiModelService;
import com.aid.aid.service.IAidAiProviderService;
import com.aid.common.exception.ServiceException;
import com.aid.common.utils.image.ImageUrlValidator;
import com.aid.compute.ComputeCredentialCodec;
import com.aid.domain.vo.AiModelConfigVo;
import com.aid.model.definition.ModelDefinitionService;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class OfficialRelayService {
    public static final String CODE = "visual_aid_official";
    public static final String BASE_URL = "https://api.aidstudio.com.cn";
    static final String USAGE_PATH = "/api/usage/token/";
    private static final String NORMAL = "0";
    private static final int MAX_RESPONSE = 1_048_576;
    private static final int MAX_MODELS = 2000;

    private final JdbcTemplate jdbc;
    private final ComputeCredentialCodec codec;
    private final IAidAiProviderService providers;
    private final IAidAiModelService models;
    private final TransactionTemplate transactions;
    private final ModelDefinitionService definitions;
    private final Map<TestCapability, TestFailure> testFailures = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>() {
                @Override
                protected boolean removeEldestEntry(Map.Entry<TestCapability, TestFailure> eldest) {
                    return size() > 512;
                }
            });
    private record TestCapability(long credentialId, long modelId, Long version, String capability) { }
    private record TestFailure(String reason, Instant expiresAt) { }

    public void recordCapabilityTest(AiModelConfigVo config, String reason) {
        if (config.getOfficialRelayCredentialId() == null || config.getCapabilityCode() == null) return;
        var key = new TestCapability(config.getOfficialRelayCredentialId(), config.getId(),
                config.getConfigVersion(), config.getCapabilityCode());
        if (reason == null) testFailures.remove(key);
        else testFailures.put(key, new TestFailure(reason, Instant.now().plus(Duration.ofMinutes(15))));
    }

    private List<CapabilityRoute> withTestResults(List<CapabilityRoute> routes, Credential credential, AidAiModel model) {
        if (credential == null || !credential.valid() || model == null) return routes;
        Instant now = Instant.now();
        return routes.stream().map(route -> {
            var observed = testFailures.get(new TestCapability(credential.id(), model.getId(),
                    model.getConfigVersion(), route.code()));
            return observed == null || !now.isBefore(observed.expiresAt()) ? route
                    : new CapabilityRoute(route.code(), route.label(), route.available(), route.reason(), observed.reason());
        }).toList();
    }
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public OfficialRelayService(JdbcTemplate jdbc, ComputeCredentialCodec codec,
                                IAidAiProviderService providers, IAidAiModelService models,
                                PlatformTransactionManager manager, ModelDefinitionService definitions) {
        this.jdbc = jdbc;
        this.codec = codec;
        this.providers = providers;
        this.models = models;
        this.transactions = new TransactionTemplate(manager);
        this.definitions = definitions;
    }

    public record Row(String modelId, String providerId, String modelCode, String upstreamModel, String name,
                      String owner, String kind, boolean selected, boolean displayed,
                      boolean authorized, long version, String reason, List<CapabilityRoute> capabilities) { }
    public record CapabilityRoute(String code, String label, boolean available, String reason, String checked) {
        CapabilityRoute(String code, String label, boolean available, String reason) {
            this(code, label, available, reason, null);
        }
    }

    public record Catalog(boolean enabled, String keyHint, Instant syncedAt, int restoreCount, List<Row> rows,
                          String baseUrl) { }
    public record Usage(Boolean unlimited, BigDecimal remaining, BigDecimal total, BigDecimal used,
                        String usageUnit, BigDecimal remainingCny, BigDecimal totalCny, BigDecimal usedCny) { }
    private record Credential(long id, long providerId, String keyHint, String encryptedKey,
                              Set<String> models, Instant syncedAt, boolean valid, String baseUrl) { }
    public record DisplayChange(long modelId, long version, boolean displayed) { }
    private record Selection(boolean selected, boolean displayed, long version) { }
    private static final Selection EMPTY_SELECTION = new Selection(false, false, 0);
    private static final class Unauthorized extends RuntimeException { }

    public Catalog catalog(long providerId) {
        AidAiProvider provider = requireProvider(providerId);
        String baseUrl = baseUrl(provider);
        Credential credential = activeCredential(providerId, baseUrl);
        Map<String, AidAiModel> modelIndex = new HashMap<>();
        Map<Long, AidAiProvider> ownerIndex = new HashMap<>();
        Map<Long, Selection> preferences = selections(providerId);
        Set<String> knownCodes = new LinkedHashSet<>();
        OfficialRelayDirectory.OWN.forEach(row -> knownCodes.add(row.modelCode()));
        if (credential != null) knownCodes.addAll(credential.models());
        var query = Wrappers.<AidAiModel>lambdaQuery().eq(AidAiModel::getDelFlag, NORMAL)
                .and(q -> {
                    q.in(AidAiModel::getModelCode, knownCodes);
                    if (!preferences.isEmpty()) q.or().in(AidAiModel::getId, preferences.keySet());
                });
        List<AidAiModel> records = models.list(query);
        Set<Long> owners = new HashSet<>();
        records.forEach(model -> { modelIndex.put(model.getModelCode(), model); owners.add(model.getProviderId()); });
        if (!owners.isEmpty()) providers.listByIds(owners).forEach(owner -> ownerIndex.put(owner.getId(), owner));
        var capabilityIndex = definitions.definitionsByIds(records.stream().map(AidAiModel::getId).toList());
        Set<Long> bound = new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT b.model_id FROM aid_ai_business_model_binding b
                JOIN aid_ai_model_func_config f ON f.func_code=b.func_code AND f.status='0' AND f.del_flag='0'
                UNION
                SELECT DISTINCT m.id FROM aid_ai_model m JOIN aid_ai_model_func_config f
                  ON IF(JSON_VALID(f.model_ids), JSON_CONTAINS(f.model_ids, CAST(m.id AS CHAR), '$')=1
                    OR JSON_CONTAINS(f.model_ids, JSON_QUOTE(CAST(m.id AS CHAR)), '$')=1, FALSE)
                WHERE f.status='0' AND f.del_flag='0'
                """, Long.class));
        boolean enabled = NORMAL.equals(provider.getStatus());
        var directory = new LinkedHashMap<String, OfficialRelayDirectory.Entry>();
        // A pending owned model becomes visible only when its local record belongs to Relay.
        OfficialRelayDirectory.OWN.stream().filter(OfficialRelayDirectory.Entry::showWithoutRecord)
                .forEach(entry -> directory.put(entry.upstream(), entry));
        for (AidAiModel model : records) {
            AidAiProvider owner = ownerIndex.get(model.getProviderId());
            var entry = OfficialRelayDirectory.resolve(model, owner);
            if (entry != null && ("OWN".equals(entry.kind()) || knownCodes.contains(entry.upstream())
                    || preferences.containsKey(model.getId())))
                directory.putIfAbsent(entry.upstream(), entry);
        }
        if (credential != null) credential.models().stream().sorted().forEach(code -> directory.putIfAbsent(code,
                new OfficialRelayDirectory.Entry(code, null, null, "UNMATCHED", false)));
        int restore = 0;
        List<Row> rows = new ArrayList<>();
        for (var entry : directory.values()) {
            AidAiModel model = modelIndex.get(entry.modelCode());
            AidAiProvider owner = model == null ? null : ownerIndex.get(model.getProviderId());
            if (OfficialRelayDirectory.resolve(model, owner) == null) {
                model = null;
                owner = null;
            }
            List<CapabilityRoute> capabilityRoutes = model == null ? List.of()
                    : capabilityRoutes(model, capabilityIndex.get(model.getId()));
            Selection value = model == null ? null : preferences.get(model.getId());
            boolean selected = value != null && value.selected();
            boolean authorized = credential != null && credential.valid() && credential.models().contains(entry.upstream());
            boolean displayed = model != null && (value == null ? authorized : value.displayed());
            String available = reason(true, credential, entry, model, owner, selected, model != null && bound.contains(model.getId()));
            if (("ACTIVE".equals(available) || "UNBOUND".equals(available))
                    && capabilityRoutes.stream().anyMatch(CapabilityRoute::available)) restore++;
            rows.add(new Row(model == null ? null : model.getId().toString(), model == null ? null : model.getProviderId().toString(),
                    model == null ? null : model.getModelCode(), entry.upstream(), model == null ? entry.upstream() : model.getModelName(),
                    owner == null ? ownerName(entry.owner()) : owner.getProviderName(), entry.kind(), selected,
                    displayed, authorized, value == null ? 0 : value.version(), enabled ? available : "PROVIDER_DISABLED",
                    withTestResults(capabilityRoutes, credential, model)));
        }
        return new Catalog(enabled, credential == null ? null : credential.keyHint(),
                credential == null ? null : credential.syncedAt(), restore, rows, baseUrl);
    }

    public void connect(long providerId, String input, String operator) {
        String baseUrl = baseUrl(requireProvider(providerId));
        String apiKey = input == null ? "" : input.trim();
        if (apiKey.isEmpty() || apiKey.length() > 1024 || apiKey.chars().anyMatch(c -> c <= 32 || c >= 127))
            throw new ServiceException("请输入有效的Relay模型 Key");
        Set<String> authorized;
        try {
            authorized = fetchModels(baseUrl, apiKey);
        } catch (Unauthorized rejected) {
            throw new ServiceException("中转 Key 无效或接口未授权");
        }
        String hint = apiKey.length() < 10 ? "••••••" : "••••••" + apiKey.substring(apiKey.length() - 4);
        String encrypted = codec.encrypt(credentialScope(providerId), apiKey);
        transactions.executeWithoutResult(transaction -> {
            lockProvider(providerId);
            requireSameBase(providerId, baseUrl);
            jdbc.update("""
                    INSERT INTO aid_ai_relay_credential(provider_id, encrypted_key, key_hint, authorized_models, synced_at, updated_by, base_url)
                    VALUES (?,?,?,?,?,?,?)
                    """, providerId, encrypted, hint, JSON.toJSONString(authorized), Timestamp.from(Instant.now()), operator, baseUrl);
        });
    }

    public void sync(long providerId, String operator) {
        String baseUrl = baseUrl(requireProvider(providerId));
        Credential credential = requireCredential(providerId, baseUrl);
        Set<String> authorized;
        try {
            authorized = fetchModels(baseUrl, key(credential));
        } catch (Unauthorized rejected) {
            jdbc.update("UPDATE aid_ai_relay_credential SET is_valid=0, synced_at=? WHERE id=?",
                    Timestamp.from(Instant.now()), credential.id());
            throw new ServiceException("中转 Key 无效或接口未授权");
        }
        transactions.executeWithoutResult(transaction -> {
            lockProvider(providerId);
            requireSameBase(providerId, baseUrl);
            if (requireCredential(providerId, baseUrl).id() != credential.id())
                throw new ServiceException("中转 Key 已更新，请重新同步");
            jdbc.update("UPDATE aid_ai_relay_credential SET authorized_models=?, synced_at=?, updated_by=?, is_valid=1 WHERE id=?",
                    JSON.toJSONString(authorized), Timestamp.from(Instant.now()), operator, credential.id());
        });
    }

    public void changeSelection(long providerId, long modelId, long version, boolean selected,
                                boolean activate, String operator) {
        transactions.executeWithoutResult(transaction -> {
            if (!lockProvider(providerId)) throw new ServiceException("请先开启Relay中转服务");
            AidAiModel model = models.getOne(Wrappers.<AidAiModel>lambdaQuery()
                    .eq(AidAiModel::getId, modelId).eq(AidAiModel::getDelFlag, NORMAL).last("FOR UPDATE"));
            AidAiProvider owner = model == null ? null : providers.getById(model.getProviderId());
            var entry = OfficialRelayDirectory.resolve(model, owner);
            if (entry == null) throw new ServiceException("找不到匹配的原模型");
            Selection current = selection(providerId, modelId);
            if (current.version() != version) throw new ServiceException("中转设置已变化，请刷新后重试");
            if (selected) {
                String state = reason(true, activeCredential(providerId, baseUrl(requireProvider(providerId))), entry, model, owner, false, false);
                if ("MODEL_DISABLED".equals(state) && activate) {
                    AidAiModel update = new AidAiModel();
                    update.setId(modelId);
                    update.setModelCode(model.getModelCode());
                    update.setConfigVersion(model.getConfigVersion());
                    update.setStatus(NORMAL);
                    if (models.updateAidAiModel(update) != 1) throw new ServiceException("模型启用失败");
                } else if (!"OFF".equals(state)) {
                    throw new ServiceException(switch (state) {
                        case "OWNER_DISABLED" -> owner.getProviderName() + " 官方厂商已关闭，请先开启厂商";
                        case "MODEL_DISABLED" -> "请先启用原模型";
                        case "NO_KEY" -> "请先连接Relay中转站";
                        case "KEY_INVALID" -> "中转 Key 无效";
                        case "NOT_AUTHORIZED" -> "当前 Key 未授权此模型";
                        case "PRICE_REQUIRED" -> "请先配置模型 SKU";
                        default -> "该模型尚未开放中转";
                    });
                }
            }
            if (current.selected() != selected) jdbc.update("""
                    INSERT INTO aid_ai_relay_selection(provider_id,model_id,selected,version,updated_by)
                    VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE selected=VALUES(selected),
                        version=VALUES(version), updated_by=VALUES(updated_by), updated_at=CURRENT_TIMESTAMP
                    """, providerId, modelId, selected, version + 1, operator);
        });
    }

    public void changeDisplay(long providerId, List<DisplayChange> changes, String operator) {
        transactions.executeWithoutResult(transaction -> {
            lockProvider(providerId);
            Credential credential = requireCredential(providerId, baseUrl(requireProvider(providerId)));
            Set<Long> changedIds = new HashSet<>();
            for (DisplayChange change : changes) {
                if (!changedIds.add(change.modelId()))
                    throw new ServiceException("目录包含重复模型，请重新同步");
            }
            Map<Long, AidAiModel> candidates = new HashMap<>();
            Set<Long> ownerIds = new HashSet<>();
            models.list(Wrappers.<AidAiModel>lambdaQuery()
                    .select(AidAiModel::getId, AidAiModel::getProviderId, AidAiModel::getModelCode,
                            AidAiModel::getRealModelCode, AidAiModel::getDelFlag, AidAiModel::getProtocol, AidAiModel::getApiSuffix)
                    .in(AidAiModel::getId, changedIds).eq(AidAiModel::getDelFlag, NORMAL)
                    .orderByAsc(AidAiModel::getId).last("FOR UPDATE")).forEach(model -> {
                candidates.put(model.getId(), model);
                ownerIds.add(model.getProviderId());
            });
            if (candidates.size() != changedIds.size()) throw new ServiceException("只能选择已匹配的官转模型");
            Map<Long, AidAiProvider> owners = new HashMap<>();
            providers.list(Wrappers.<AidAiProvider>lambdaQuery().in(AidAiProvider::getId, ownerIds)
                    .select(AidAiProvider::getId, AidAiProvider::getProviderCode, AidAiProvider::getProviderCategory,
                            AidAiProvider::getDelFlag)).forEach(owner -> owners.put(owner.getId(), owner));
            Map<Long, Selection> preferences = selections(providerId);
            List<Object[]> updates = new ArrayList<>();
            for (DisplayChange change : changes) {
                AidAiModel model = candidates.get(change.modelId());
                var entry = OfficialRelayDirectory.resolve(model, owners.get(model.getProviderId()));
                if (entry == null || !"OFFICIAL".equals(entry.kind()))
                    throw new ServiceException("只能选择已匹配的官转模型");
                boolean authorized = credential.valid() && credential.models().contains(entry.upstream());
                if (change.displayed() && !authorized) throw new ServiceException("当前 Key 未授权此模型");
                Selection current = preferences.get(change.modelId());
                if (current == null) current = new Selection(false, authorized, 0);
                if (current.version() != change.version())
                    throw new ServiceException("中转设置已变化，请刷新目录后重试");
                if (current.selected() && !change.displayed())
                    throw new ServiceException("请先关闭该模型的中转开关");
                if (current.displayed() != change.displayed()) {
                    updates.add(new Object[]{providerId, change.modelId(), change.displayed(), current.version() + 1, operator});
                }
            }
            if (!updates.isEmpty()) jdbc.batchUpdate("""
                    INSERT INTO aid_ai_relay_selection(provider_id,model_id,selected,displayed,version,updated_by)
                    VALUES (?,?,0,?,?,?) ON DUPLICATE KEY UPDATE displayed=VALUES(displayed),
                        version=VALUES(version), updated_by=VALUES(updated_by), updated_at=CURRENT_TIMESTAMP
                    """, updates);
        });
    }

    private Map<Long, Selection> selections(long providerId) {
        return jdbc.query("SELECT model_id, selected, displayed, version FROM aid_ai_relay_selection WHERE provider_id=?",
                result -> {
                    Map<Long, Selection> values = new HashMap<>();
                    while (result.next()) values.put(result.getLong(1),
                            new Selection(result.getBoolean(2), result.getBoolean(3), result.getLong(4)));
                    return values;
                }, providerId);
    }

    private Selection selection(long providerId, long modelId) {
        return jdbc.query("""
                SELECT selected, displayed, version FROM aid_ai_relay_selection WHERE provider_id=? AND model_id=?
                """, (row, index) -> new Selection(row.getBoolean(1), row.getBoolean(2), row.getLong(3)), providerId, modelId)
                .stream().findFirst().orElse(EMPTY_SELECTION);
    }

    /** 业务模型目录和新任务使用同样的选择条件。 */
    public Set<Long> eligibleIds(List<AidAiModel> candidates, List<AidAiProvider> owners) {
        Map<Long, AidAiProvider> ownerMap = new HashMap<>();
        owners.forEach(owner -> ownerMap.put(owner.getId(), owner));
        Map<Long, OfficialRelayDirectory.Entry> possible = new HashMap<>();
        for (AidAiModel model : candidates) {
            var entry = OfficialRelayDirectory.resolve(model, ownerMap.get(model.getProviderId()));
            if (entry != null) possible.put(model.getId(), entry);
        }
        if (possible.isEmpty()) return Set.of();
        AidAiProvider relay = enabledProvider();
        if (relay == null) return Set.of();
        Credential credential = activeCredential(relay.getId(), baseUrl(relay));
        if (credential == null) return Set.of();
        Set<Long> selectedIds = new HashSet<>(jdbc.queryForList(
                "SELECT model_id FROM aid_ai_relay_selection WHERE provider_id=? AND selected=1", Long.class, relay.getId()));
        Set<Long> result = new HashSet<>();
        selectedIds.retainAll(possible.keySet());
        if (selectedIds.isEmpty()) return Set.of();
        var capabilityIndex = definitions.definitionsByIds(new ArrayList<>(selectedIds));
        for (AidAiModel model : candidates) {
            if (selectedIds.contains(model.getId())
                    && usable(credential, possible.get(model.getId()), model, ownerMap.get(model.getProviderId()))
                    && supportsAnyCapability(model, capabilityIndex.get(model.getId())))
                result.add(model.getId());
        }
        return result;
    }

    public static String effectiveProviderCode(AiModelConfigVo config) {
        return config.getOfficialRelayCredentialId() != null ? CODE : config.getProviderCode();
    }

    /** 管理监控仅查询已选中且授权的模型；不读取密钥与目录明细。 */
    public Set<Long> activeMonitorModelIds(AidAiProvider relay, List<AidAiModel> candidates,
                                           Map<Long, AidAiProvider> owners) {
        if (relay == null || !NORMAL.equals(relay.getStatus())) return Set.of();
        Set<Long> selectedIds = new HashSet<>(jdbc.queryForList("""
                SELECT s.model_id
                FROM aid_ai_relay_selection s
                JOIN aid_ai_model m ON m.id=s.model_id AND m.status='0' AND m.del_flag='0'
                JOIN aid_ai_relay_credential c ON c.id=(
                    SELECT latest.id FROM aid_ai_relay_credential latest
                    WHERE latest.provider_id=? AND BINARY latest.base_url=BINARY ?
                    ORDER BY latest.id DESC LIMIT 1
                ) AND c.is_valid=1
                WHERE s.provider_id=? AND s.selected=1
                  AND JSON_CONTAINS(c.authorized_models, JSON_QUOTE(m.real_model_code))
                  AND (m.provider_id<>? OR NULLIF(TRIM(m.billing_rule_json),'') IS NOT NULL)
                """, Long.class, relay.getId(), baseUrl(relay), relay.getId(), relay.getId()));
        if (selectedIds.isEmpty()) return Set.of();

        var capabilities = definitions.definitionsByIds(new ArrayList<>(selectedIds));
        Set<Long> active = new HashSet<>();
        for (AidAiModel model : candidates) {
            if (!selectedIds.contains(model.getId()) || !NORMAL.equals(model.getStatus())) continue;
            var entry = OfficialRelayDirectory.resolve(model, owners.get(model.getProviderId()));
            if (entry != null && !ownerDisabled(entry, owners.get(model.getProviderId())) && supportsAnyCapability(model, capabilities.get(model.getId()))) {
                active.add(model.getId());
            }
        }
        return active;
    }

    public java.util.function.Consumer<AiModelConfigVo> selectedConnection(AidAiModel model, AidAiProvider owner) {
        var entry = OfficialRelayDirectory.resolve(model, owner);
        if (entry == null) return null;
        AidAiProvider relay = enabledProvider();
        if (relay == null) return null;
        Integer selected = jdbc.queryForObject("""
                SELECT COUNT(*) FROM aid_ai_relay_selection WHERE provider_id=? AND model_id=? AND selected=1
                """, Integer.class, relay.getId(), model.getId());
        if (selected == null || selected == 0) return null;
        if (ownerDisabled(entry, owner)) throw new ServiceException(owner.getProviderName() + " 官方厂商已关闭，请联系管理员开启");
        Credential credential = activeCredential(relay.getId(), baseUrl(relay));
        if (!usable(credential, entry, model, owner)) return null;
        return config -> {
            applyCredential(config, credential, relay);
            config.setOfficialRelayUpstream(config.getRealModelCode());
        };
    }

    /** 厂商分页只读当前页的路由命中结果，不读取密钥或整个中转目录。 */
    public Set<Long> activeOfficialPageIds(List<AidAiModel> page) {
        List<Long> ids = page.stream().filter(model -> NORMAL.equals(model.getStatus())
                        && OfficialRelayDirectory.resolveOfficial(model, null) != null)
                .map(AidAiModel::getId).toList();
        if (ids.isEmpty()) return Set.of();
        var params = new ArrayList<Object>();
        params.add(CODE);
        params.addAll(ids);
        String placeholders = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        Map<Long, String> authorized = jdbc.query("""
                SELECT s.model_id, owner.provider_code
                FROM aid_ai_provider relay
                JOIN aid_ai_relay_selection s ON s.provider_id=relay.id AND s.selected=1
                JOIN aid_ai_model m ON m.id=s.model_id AND m.status='0' AND m.del_flag='0'
                JOIN aid_ai_provider owner ON owner.id=m.provider_id AND owner.provider_category='OFFICIAL'
                    AND owner.del_flag='0' AND owner.status='0'
                JOIN aid_ai_relay_credential c ON c.id=(
                    SELECT latest.id FROM aid_ai_relay_credential latest WHERE latest.provider_id=relay.id
                    AND BINARY latest.base_url=BINARY COALESCE(NULLIF(relay.base_url,''),'https://api.aidstudio.com.cn')
                    ORDER BY latest.id DESC LIMIT 1
                ) AND c.is_valid=1
                WHERE relay.provider_code=? AND relay.status='0' AND relay.del_flag='0'
                  AND JSON_CONTAINS(c.authorized_models, JSON_QUOTE(m.model_code))
                  AND s.model_id IN (%s)
                """.formatted(placeholders), result -> {
                    Map<Long, String> matches = new HashMap<>();
                    while (result.next()) matches.put(result.getLong(1), result.getString(2));
                    return matches;
                }, params.toArray());
        Set<Long> active = new HashSet<>();
        for (AidAiModel model : page) {
            String owner = authorized.get(model.getId());
            if (owner == null) continue;
            var entry = OfficialRelayDirectory.resolveOfficial(model, owner);
            List<ModelCapabilityDefinition> structured = Boolean.TRUE.equals(model.getStructuredCapabilities())
                    ? model.getCapabilities() : List.of();
            if (entry != null && supportsAnyCapability(model, structured)) active.add(model.getId());
        }
        return active;
    }

    public AiModelConfigVo taskCredentials(long credentialId, long modelId) {
        Credential credential = jdbc.query("""
                SELECT c.* FROM aid_ai_relay_credential c JOIN aid_ai_provider p ON p.id=c.provider_id
                WHERE c.id=? AND p.provider_code=? LIMIT 1
                """, (row, index) -> mapCredential(row), credentialId, CODE)
                .stream().findFirst().orElseThrow(() -> new ServiceException("任务中转凭证版本不可用"));
        AidAiModel model = models.getById(modelId);
        if (model == null) throw new ServiceException("任务模型不可用");
        AiModelConfigVo restored = new AiModelConfigVo();
        restored.setId(modelId);
        restored.setProviderId(model.getProviderId());
        restored.setScheduleStrategyJson(model.getScheduleStrategyJson());
        applyCredential(restored, credential, requireProvider(credential.providerId()));
        return restored;
    }

    public AiModelConfigVo taskQueryCredentials(long credentialId, long modelId, String capabilityCode, String bindingCode) {
        AiModelConfigVo config = taskCredentials(credentialId, modelId);
        if (Objects.equals(config.getProviderId(), config.getOfficialRelayProviderId())
                || capabilityCode == null || bindingCode == null) return config;
        // Read just the original binding's query settings. The task's connection still comes from its Relay credential.
        jdbc.query("""
                SELECT b.protocol,
                       COALESCE(NULLIF(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(b.definition_json, '$.taskQuerySuffix')), 'null'), ''),
                                p.task_query_suffix) AS query_path
                FROM aid_ai_model_protocol_binding b
                JOIN aid_ai_provider p ON p.id=?
                WHERE b.model_id=? AND b.capability_code=? AND b.binding_code=?
                """, rs -> {
            config.setProtocol(rs.getString("protocol"));
            config.setTaskQuerySuffix(rs.getString("query_path"));
        }, config.getProviderId(), modelId, capabilityCode, bindingCode);
        return config;
    }

    private void applyCredential(AiModelConfigVo target, Credential credential, AidAiProvider relay) {
        target.setOfficialRelayCredentialId(credential.id());
        target.setOfficialRelayProviderId(relay.getId());
        target.setProviderScheduleStrategyJson(relay.getScheduleStrategyJson());
        target.setBaseUrl(credential.baseUrl());
        target.setApiKey(key(credential));
        target.setApiSecret(null);
        target.setExtraHeadersJson(null);
        target.setExtraQueryJson(null);
        target.setSupportsCallback(false);
    }

    public Usage usage(long providerId) {
        String baseUrl = baseUrl(requireProvider(providerId));
        String apiKey = key(requireCredential(providerId, baseUrl));
        JSONObject payload;
        try {
            payload = request(baseUrl, USAGE_PATH, apiKey);
        } catch (Unauthorized rejected) {
            throw new ServiceException("中转 Key 无效或额度接口未授权");
        }
        JSONObject data = payload.getJSONObject("data");
        if (data == null) throw new ServiceException("中转站未提供令牌额度");
        JSONObject status = null;
        try {
            status = request(baseUrl, "/api/status", null).getJSONObject("data");
        } catch (ServiceException | Unauthorized unavailable) {
            // 非 New API 站点可能没有公开的换算参数，仍可显示 Key 返回的配额。
        }
        return usageSummary(data, status);
    }

    static Usage usageSummary(JSONObject usage, JSONObject status) {
        BigDecimal remaining = usage.getBigDecimal("total_available");
        BigDecimal total = usage.getBigDecimal("total_granted");
        BigDecimal used = usage.getBigDecimal("total_used");
        String unit = status != null && "TOKENS".equals(status.getString("quota_display_type")) ? "Token" : "计费配额";
        BigDecimal quotaPerUnit = status == null ? null : status.getBigDecimal("quota_per_unit");
        BigDecimal exchangeRate = status == null ? null : status.getBigDecimal("usd_exchange_rate");
        return new Usage(usage.getBoolean("unlimited_quota"), remaining, total, used, unit,
                toCny(remaining, quotaPerUnit, exchangeRate), toCny(total, quotaPerUnit, exchangeRate),
                toCny(used, quotaPerUnit, exchangeRate));
    }

    private static BigDecimal toCny(BigDecimal amount, BigDecimal quotaPerUnit, BigDecimal exchangeRate) {
        if (amount == null || quotaPerUnit == null || quotaPerUnit.signum() <= 0
                || exchangeRate == null || exchangeRate.signum() <= 0) return null;
        return amount.multiply(exchangeRate).divide(quotaPerUnit, 6, RoundingMode.HALF_UP);
    }

    private Set<String> fetchModels(String baseUrl, String apiKey) {
        JSONArray data = request(baseUrl, "/v1/models", apiKey).getJSONArray("data");
        if (data == null || data.size() > MAX_MODELS) throw new ServiceException("中转站返回的模型目录格式异常");
        Set<String> result = new LinkedHashSet<>();
        for (int index = 0; index < data.size(); index++) {
            JSONObject model = data.getJSONObject(index);
            String id = model == null ? null : model.getString("id");
            if (id != null && !id.isBlank() && id.length() <= 255 && id.chars().noneMatch(Character::isISOControl)) result.add(id);
        }
        return result;
    }

    private JSONObject request(String baseUrl, String path, String apiKey) {
        if (!ImageUrlValidator.isValidImageUrl(baseUrl)) throw new ServiceException("Relay API 地址无法访问");
        var builder = HttpRequest.newBuilder(URI.create(baseUrl + path)).timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json").GET();
        if (apiKey != null) builder.header("Authorization", "Bearer " + apiKey);
        HttpRequest request = builder.build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                int status = response.statusCode();
                if (status == 401 || status == 403) throw new Unauthorized();
                if (status != 200) throw new ServiceException("中转站接口暂不可用（HTTP " + status + "）");
                byte[] bytes = body.readNBytes(MAX_RESPONSE + 1);
                if (bytes.length > MAX_RESPONSE) throw new ServiceException("中转站响应超过大小限制");
                JSONObject json = JSON.parseObject(new String(bytes, StandardCharsets.UTF_8));
                if (json == null || Boolean.FALSE.equals(json.getBoolean("success")) || json.get("error") != null)
                    throw new ServiceException("中转站未返回有效数据");
                return json;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ServiceException("中转站查询已中断");
        } catch (IOException | com.alibaba.fastjson2.JSONException failure) {
            throw new ServiceException("中转站查询失败，请稍后重试");
        }
    }

    private Credential activeCredential(long providerId, String baseUrl) {
        return jdbc.query("""
                SELECT * FROM aid_ai_relay_credential WHERE provider_id=? AND BINARY base_url=BINARY ?
                ORDER BY id DESC LIMIT 1
                """, (row, index) -> mapCredential(row), providerId, baseUrl).stream().findFirst().orElse(null);
    }

    private static Credential mapCredential(java.sql.ResultSet row) throws java.sql.SQLException {
        return new Credential(row.getLong("id"), row.getLong("provider_id"), row.getString("key_hint"),
                row.getString("encrypted_key"), Set.copyOf(JSON.parseArray(row.getString("authorized_models"), String.class)),
                row.getTimestamp("synced_at").toInstant(), row.getBoolean("is_valid"), row.getString("base_url"));
    }

    private Credential requireCredential(long providerId, String baseUrl) {
        Credential credential = activeCredential(providerId, baseUrl);
        if (credential == null) throw new ServiceException("请先连接Relay中转站");
        return credential;
    }

    public void updateConnection(long providerId, String expectedBaseUrl, String input, String operator) {
        String baseUrl = normalizeBaseUrl(input);
        if (!ImageUrlValidator.isValidImageUrl(baseUrl)) throw new ServiceException("请输入可访问的公网 HTTPS 地址");
        transactions.executeWithoutResult(transaction -> {
            lockProvider(providerId);
            requireSameBase(providerId, expectedBaseUrl);
            jdbc.update("UPDATE aid_ai_provider SET base_url=?, update_by=?, update_time=CURRENT_TIMESTAMP WHERE id=?",
                    baseUrl, operator, providerId);
        });
    }

    /** 通用编辑器更新 Relay 的供应商设置，连接密钥仍由独立授权记录管理。 */
    public int updateProviderSettings(AidAiProvider current, AidAiProvider input, String operator) {
        AidAiProvider update = new AidAiProvider();
        update.setId(current.getId());
        update.setProviderName(input.getProviderName());
        update.setLogoUrl(input.getLogoUrl());
        update.setDisplayOrder(input.getDisplayOrder());
        update.setRemark(input.getRemark());
        update.setOfficialDocUrl(input.getOfficialDocUrl());
        update.setApiKeyApplyUrl(input.getApiKeyApplyUrl());
        update.setStatus(input.getStatus());
        update.setSupportsCallback(false);
        update.setUpdateBy(operator);
        String address = input.getBaseUrl() == null ? baseUrl(current) : normalizeBaseUrl(input.getBaseUrl());
        if (!address.equals(baseUrl(current)) && !ImageUrlValidator.isValidImageUrl(address)) {
            throw new ServiceException("请输入可访问的公网 HTTPS 地址");
        }
        update.setBaseUrl(address);
        if (input.getScheduleStrategyJson() != null) {
            JSONObject strategy = JSON.parseObject(input.getScheduleStrategyJson());
            if (strategy == null) strategy = new JSONObject();
            strategy.put("supportsCallback", false);
            strategy.put("dispatchMode", "POLL_ONLY");
            strategy.remove("callbackBaseUrl");
            update.setScheduleStrategyJson(strategy.toJSONString());
        }
        return transactions.execute(transaction -> {
            lockProvider(current.getId());
            requireSameBase(current.getId(), baseUrl(current));
            return providers.updateAidAiProvider(update);
        });
    }

    private void requireSameBase(long providerId, String expected) {
        if (!baseUrl(requireProvider(providerId)).equals(expected)) throw new ServiceException("Relay 地址已更新，请刷新后重试");
    }

    private static String baseUrl(AidAiProvider provider) {
        String value = provider.getBaseUrl();
        return value == null || value.isBlank() ? BASE_URL : value;
    }

    static String normalizeBaseUrl(String input) {
        try {
            URI uri = URI.create(input.trim());
            String path = uri.getRawPath().replaceAll("/+$", "");
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && (path.isEmpty() || "/v1".equals(path)) && (uri.getPort() == -1 || uri.getPort() == 443)) {
                return "https://" + uri.getHost().toLowerCase(java.util.Locale.ROOT);
            }
        } catch (IllegalArgumentException | NullPointerException invalid) {
            // 用统一的中文错误提示返回非法地址。
        }
        throw new ServiceException("请输入 HTTPS 站点地址，可带 /v1");
    }

    private String key(Credential credential) {
        try {
            return codec.decrypt(credentialScope(credential.providerId()), credential.encryptedKey());
        } catch (IllegalStateException invalid) {
            throw new ServiceException("无法读取中转凭证，请检查部署密钥");
        }
    }

    private String credentialScope(long providerId) {
        return CODE + ":" + providerId;
    }

    private AidAiProvider requireProvider(long providerId) {
        AidAiProvider provider = providers.getById(providerId);
        if (provider == null || !CODE.equals(provider.getProviderCode()) || !NORMAL.equals(provider.getDelFlag()))
            throw new ServiceException("Relay官方中转供应商不存在");
        return provider;
    }

    private boolean lockProvider(long providerId) {
        return jdbc.query("""
                SELECT status FROM aid_ai_provider WHERE id=? AND provider_code=? AND del_flag='0' FOR UPDATE
                """, (row, index) -> NORMAL.equals(row.getString(1)), providerId, CODE)
                .stream().findFirst().orElseThrow(() -> new ServiceException("Relay官方中转供应商不存在"));
    }

    private AidAiProvider enabledProvider() {
        return providers.getOne(Wrappers.<AidAiProvider>lambdaQuery().eq(AidAiProvider::getProviderCode, CODE)
                .eq(AidAiProvider::getStatus, NORMAL).eq(AidAiProvider::getDelFlag, NORMAL), false);
    }

    private static List<CapabilityRoute> capabilityRoutes(AidAiModel model,
                                                          List<ModelCapabilityDefinition> capabilities) {
        if (capabilities == null || capabilities.isEmpty()) {
            return List.of(new CapabilityRoute(model.getGenerateMode(), model.getGenerateMode(), true, null));
        }
        var result = new ArrayList<CapabilityRoute>();
        for (var capability : capabilities) {
            if (!Boolean.TRUE.equals(capability.getEnabled())) {
                result.add(new CapabilityRoute(capability.getCode(), capability.getLabel(), false, "原模型能力未启用"));
                continue;
            }
            boolean enabled = capability.getBindings().stream().anyMatch(binding -> Boolean.TRUE.equals(binding.getEnabled()));
            result.add(new CapabilityRoute(capability.getCode(), capability.getLabel(), enabled,
                    enabled ? null : "原模型未启用调用协议"));
        }
        return result;
    }

    private static boolean supportsAnyCapability(AidAiModel model, List<ModelCapabilityDefinition> capabilities) {
        return capabilityRoutes(model, capabilities).stream().anyMatch(CapabilityRoute::available);
    }

    private static boolean ownerDisabled(OfficialRelayDirectory.Entry entry, AidAiProvider owner) {
        return "OFFICIAL".equals(entry.kind()) && owner != null && !NORMAL.equals(owner.getStatus());
    }

    private static boolean usable(Credential credential, OfficialRelayDirectory.Entry entry, AidAiModel model, AidAiProvider owner) {
        String state = reason(true, credential, entry, model, owner, true, true);
        return "ACTIVE".equals(state);
    }

    private static String reason(boolean enabled, Credential credential, OfficialRelayDirectory.Entry entry,
                                 AidAiModel model, AidAiProvider owner, boolean selected, boolean bound) {
        if (!enabled) return "PROVIDER_DISABLED";
        if (ownerDisabled(entry, owner)) return "OWNER_DISABLED";
        if (credential == null) return "NO_KEY";
        if (!credential.valid()) return "KEY_INVALID";
        if (!credential.models().contains(entry.upstream())) return "NOT_AUTHORIZED";
        if (model == null) return "UNMATCHED";
        if ("OWN".equals(entry.kind()) && (model.getBillingRuleJson() == null || model.getBillingRuleJson().isBlank()))
            return "PRICE_REQUIRED";
        if (!NORMAL.equals(model.getStatus())) return "MODEL_DISABLED";
        if (!selected) return "OFF";
        return bound ? "ACTIVE" : "UNBOUND";
    }

    private static String ownerName(String code) {
        if (code == null) return null;
        return switch (code) {
            case CODE -> "Relay";
            case "volcengine" -> "火山引擎";
            case "dashscope" -> "阿里云百炼";
            case "sand_ai" -> "Sand AI";
            case "kling" -> "可灵";
            case "deepseek" -> "DeepSeek";
            default -> code;
        };
    }
}
