package vn.unicom.thi360.catalog.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.catalog.api.CatalogDescendantNodeResponse;
import vn.unicom.thi360.catalog.api.CatalogInheritedRefResponse;
import vn.unicom.thi360.catalog.api.CatalogItemRefResponse;
import vn.unicom.thi360.catalog.api.CombinationSubjectResponse;
import vn.unicom.thi360.catalog.api.CombinationVersionResponse;
import vn.unicom.thi360.catalog.domain.CatalogGroup;
import vn.unicom.thi360.catalog.domain.CatalogItem;
import vn.unicom.thi360.catalog.domain.CatalogNormalizer;
import vn.unicom.thi360.catalog.infrastructure.CatalogGroupRepository;
import vn.unicom.thi360.catalog.infrastructure.CatalogItemRepository;
import vn.unicom.thi360.catalog.spi.CatalogCombinationSubjectView;
import vn.unicom.thi360.catalog.spi.CatalogCombinationView;
import vn.unicom.thi360.catalog.spi.CatalogGroupKind;
import vn.unicom.thi360.catalog.spi.CatalogItemRefView;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.catalog.spi.CatalogReadScope;
import vn.unicom.thi360.catalog.spi.CatalogStatus;
@Service
public class CatalogLookupImpl implements CatalogLookup, CatalogReadScope {

    private final CatalogGroupRepository catalogGroupRepository;
    private final CatalogItemRepository catalogItemRepository;
    private final CatalogSupportDao catalogSupportDao;
    private final CatalogQueryService catalogQueryService;
    private final JdbcTemplate jdbcTemplate;
    private final ThreadLocal<Map<Read, Object>> scopedReads = new ThreadLocal<>();

    public CatalogLookupImpl(
            CatalogGroupRepository catalogGroupRepository,
            CatalogItemRepository catalogItemRepository,
            CatalogSupportDao catalogSupportDao,
            CatalogQueryService catalogQueryService,
            JdbcTemplate jdbcTemplate) {
        this.catalogGroupRepository = catalogGroupRepository;
        this.catalogItemRepository = catalogItemRepository;
        this.catalogSupportDao = catalogSupportDao;
        this.catalogQueryService = catalogQueryService;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public <T> T call(Supplier<T> work) {
        if (scopedReads.get() != null) {
            return work.get();
        }
        scopedReads.set(new HashMap<>());
        try {
            return work.get();
        } finally {
            scopedReads.remove();
        }
    }

    private record Read(String method, Object arguments) {
    }

    @SuppressWarnings("unchecked")
    private <T> T scoped(String method, Object arguments, Supplier<T> read) {
        Map<Read, Object> reads = scopedReads.get();
        if (reads == null) {
            return read.get();
        }
        Read key = new Read(method, arguments);
        if (reads.containsKey(key)) {
            return (T) reads.get(key);
        }
        T value = read.get();
        // Every caller in the scope gets the same instance; a list must not change under the next one.
        if (value instanceof List<?> list) {
            value = (T) List.copyOf(list);
        }
        reads.put(key, value);
        return value;
    }

    @Override
    @Transactional(readOnly = true)
    public long revision() {
        Long value = jdbcTemplate.queryForObject(
                "SELECT revision FROM catalog.catalog_revision WHERE id = 1", Long.class);
        return value == null ? 0L : value;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CatalogItemView> listActiveGroupItems(String groupCode) {
        String normGroup = CatalogNormalizer.normalizeCode(groupCode);
        if (normGroup == null) {
            return List.of();
        }
        return scoped("listActiveGroupItems", normGroup, () -> activeGroupItems(normGroup));
    }

    private List<CatalogItemView> activeGroupItems(String normGroup) {
        CatalogGroup group = catalogGroupRepository.findByCodeNormalized(normGroup).orElse(null);
        if (group == null || group.getStatus() != CatalogStatus.ACTIVE) {
            return List.of();
        }
        // Same shape as listGroupItems (UNI-3043, UNI-3047): a correlated NOT EXISTS on the table lets the planner read
        // the whole group again for every item.
        String sql =
                """
                WITH inactive AS MATERIALIZED (
                    SELECT anc.path FROM catalog.catalog_item anc
                    WHERE anc.group_id = ? AND anc.status <> 1
                )
                SELECT n.id, n.code, n.code_normalized, n.value, n.name_vi, n.name_en, n.status,
                       n.is_system, n.parent_id, n.depth, n.path
                FROM catalog.catalog_item n
                WHERE n.group_id = ?
                  AND n.status = 1
                  AND NOT EXISTS (SELECT 1 FROM inactive anc WHERE n.path LIKE anc.path || '%')
                ORDER BY n.display_order ASC, n.code_normalized ASC, n.id ASC""";
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new CatalogItemView(
                        rs.getObject("id", UUID.class),
                        group.getId(),
                        group.getCode(),
                        rs.getString("code"),
                        rs.getString("code_normalized"),
                        rs.getInt("value"),
                        rs.getString("name_vi"),
                        rs.getString("name_en"),
                        CatalogStatus.fromCode(rs.getShort("status")),
                        CatalogStatus.ACTIVE,
                        rs.getBoolean("is_system"),
                        rs.getObject("parent_id", UUID.class),
                        rs.getShort("depth"),
                        rs.getString("path")),
                group.getId(),
                group.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CatalogItemView> listGroupItems(String groupCode) {
        String normGroup = CatalogNormalizer.normalizeCode(groupCode);
        if (normGroup == null) {
            return List.of();
        }
        return scoped("listGroupItems", normGroup, () -> groupItems(normGroup));
    }

    private List<CatalogItemView> groupItems(String normGroup) {
        CatalogGroup group = catalogGroupRepository.findByCodeNormalized(normGroup).orElse(null);
        if (group == null || group.getStatus() != CatalogStatus.ACTIVE) {
            return List.of();
        }
        // The inactive items are read once (UNI-3043): a correlated NOT EXISTS in the select list runs per row and reads
        // the whole group each time, quadratic on a MAPID tree of thousands of nodes.
        String sql =
                """
                WITH inactive AS MATERIALIZED (
                    SELECT anc.path FROM catalog.catalog_item anc
                    WHERE anc.group_id = ? AND anc.status <> 1
                )
                SELECT n.id, n.code, n.code_normalized, n.value, n.name_vi, n.name_en, n.status,
                       n.is_system, n.parent_id, n.depth, n.path,
                       CASE WHEN n.status = 1 AND NOT EXISTS (
                           SELECT 1 FROM inactive anc WHERE n.path LIKE anc.path || '%'
                       ) THEN 1 ELSE 2 END AS effective_status
                FROM catalog.catalog_item n
                WHERE n.group_id = ?
                ORDER BY n.display_order ASC, n.code_normalized ASC, n.id ASC""";
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new CatalogItemView(
                        rs.getObject("id", UUID.class),
                        group.getId(),
                        group.getCode(),
                        rs.getString("code"),
                        rs.getString("code_normalized"),
                        rs.getInt("value"),
                        rs.getString("name_vi"),
                        rs.getString("name_en"),
                        CatalogStatus.fromCode(rs.getShort("status")),
                        CatalogStatus.fromCode(rs.getShort("effective_status")),
                        rs.getBoolean("is_system"),
                        rs.getObject("parent_id", UUID.class),
                        rs.getShort("depth"),
                        rs.getString("path")),
                group.getId(),
                group.getId());
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, List<CatalogItemRefView>> findEffectiveItemRefs(Collection<UUID> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return Map.of();
        }
        List<UUID> ids = List.copyOf(new LinkedHashSet<>(itemIds));
        Map<UUID, List<CatalogItemRefResponse>> own = catalogSupportDao.loadOwnRefs(ids);
        UUID groupId = catalogItemRepository.findGroupIdById(ids.getFirst()).orElse(null);
        Map<UUID, List<CatalogInheritedRefResponse>> inherited =
                groupId == null ? Map.of() : catalogSupportDao.loadInheritedRefs(groupId, ids);

        Map<UUID, List<CatalogItemRefView>> result = new LinkedHashMap<>();
        for (UUID itemId : ids) {
            LinkedHashMap<UUID, CatalogItemRefView> merged = new LinkedHashMap<>();
            for (CatalogItemRefResponse ref : own.getOrDefault(itemId, List.of())) {
                merged.put(ref.refItemId(), toRefView(ref));
            }
            for (CatalogInheritedRefResponse ref : inherited.getOrDefault(itemId, List.of())) {
                merged.putIfAbsent(ref.refItemId(), toRefView(ref));
            }
            if (!merged.isEmpty()) {
                result.put(itemId, List.copyOf(merged.values()));
            }
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public List<CatalogCombinationView> listCurrentCombinations(String groupCode) {
        String normGroup = CatalogNormalizer.normalizeCode(groupCode);
        if (normGroup == null) {
            return List.of();
        }
        return scoped("listCurrentCombinations", normGroup, () -> currentCombinations(normGroup));
    }

    private List<CatalogCombinationView> currentCombinations(String normGroup) {
        CatalogGroup group = catalogGroupRepository.findByCodeNormalized(normGroup).orElse(null);
        if (group == null
                || group.getStatus() != CatalogStatus.ACTIVE
                || group.getKind() != CatalogGroupKind.COMBINATION) {
            return List.of();
        }
        List<CatalogItemView> items = listActiveGroupItems(normGroup);
        if (items.isEmpty()) {
            return List.of();
        }
        Map<UUID, CombinationVersionResponse> byItem = catalogSupportDao.loadCurrentCombinations(
                items.stream().map(CatalogItemView::id).toList());
        List<CatalogCombinationView> result = new ArrayList<>(items.size());
        for (CatalogItemView item : items) {
            CombinationVersionResponse combination = byItem.get(item.id());
            if (combination == null || combination.examStatus() != CatalogStatus.ACTIVE) {
                continue;
            }
            result.add(new CatalogCombinationView(
                    item.id(),
                    item.code(),
                    item.nameVi(),
                    item.nameEn(),
                    combination.examItemId(),
                    combination.examCode(),
                    combination.examNameVi(),
                    combination.examNameEn(),
                    combination.branch(),
                    combination.versionNo(),
                    combination.subjects().stream()
                            .sorted(java.util.Comparator.comparingInt(CombinationSubjectResponse::position))
                            .map(s -> new CatalogCombinationSubjectView(
                                    s.subjectItemId(), s.code(), s.nameVi(), s.nameEn()))
                            .toList()));
        }
        return result;
    }
    @Override
    @Transactional(readOnly = true)
    public List<CatalogCombinationView> listCombinations(UUID examItemId) {
        if (examItemId == null) {
            return List.of();
        }
        return listCurrentCombinations("SUBJECT_COMBINATION").stream()
                .filter(combo -> examItemId.equals(combo.examItemId()))
                .toList();
    }

    private static CatalogItemRefView toRefView(CatalogItemRefResponse ref) {
        return new CatalogItemRefView(
                ref.refItemId(),
                ref.refGroupCode(),
                ref.code(),
                ref.nameVi(),
                ref.nameEn(),
                ref.status());
    }

    private static CatalogItemRefView toRefView(CatalogInheritedRefResponse ref) {
        return new CatalogItemRefView(
                ref.refItemId(),
                ref.refGroupCode(),
                ref.code(),
                ref.nameVi(),
                ref.nameEn(),
                ref.status());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CatalogItemView> findActiveItem(String groupCode, String itemCode) {
        String normGroup = CatalogNormalizer.normalizeCode(groupCode);
        String normItem = CatalogNormalizer.normalizeCode(itemCode);
        if (normGroup == null || normItem == null) {
            return Optional.empty();
        }
        return scoped("findActiveItem", List.of(normGroup, normItem), () -> activeItem(normGroup, normItem));
    }

    private Optional<CatalogItemView> activeItem(String normGroup, String normItem) {
        CatalogGroup group = catalogGroupRepository.findByCodeNormalized(normGroup).orElse(null);
        if (group == null || group.getStatus() != CatalogStatus.ACTIVE) {
            return Optional.empty();
        }
        CatalogItem item = catalogItemRepository
                .findByGroupIdAndCodeNormalized(group.getId(), normItem)
                .orElse(null);
        if (item == null || item.getStatus() != CatalogStatus.ACTIVE) {
            return Optional.empty();
        }
        Set<UUID> inactive =
                catalogSupportDao.findInactiveEffectiveItemIds(group.getId(), List.of(item.getId()));
        if (inactive.contains(item.getId())) {
            return Optional.empty();
        }
        return Optional.of(toView(group, item, CatalogStatus.ACTIVE));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CatalogItemView> findItem(UUID id) {
        if (id == null) {
            return Optional.empty();
        }
        return scoped("findItem", id, () -> item(id));
    }

    private Optional<CatalogItemView> item(UUID id) {
        CatalogItem item = catalogItemRepository.findById(id).orElse(null);
        if (item == null) {
            return Optional.empty();
        }
        CatalogGroup group = catalogGroupRepository.findById(item.getGroupId()).orElse(null);
        if (group == null) {
            return Optional.empty();
        }
        Set<UUID> inactive =
                catalogSupportDao.findInactiveEffectiveItemIds(group.getId(), List.of(item.getId()));
        CatalogStatus effectiveStatus = inactive.contains(item.getId())
                ? CatalogStatus.INACTIVE
                : CatalogStatus.ACTIVE;
        return Optional.of(toView(group, item, effectiveStatus));
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findLeafIdsUnder(UUID nodeId) {
        if (nodeId == null) {
            return List.of();
        }
        CatalogItem node = catalogItemRepository.findById(nodeId).orElse(null);
        if (node == null) {
            return List.of();
        }
        CatalogGroup group = catalogGroupRepository.findById(node.getGroupId()).orElse(null);
        if (group == null
                || group.getKind() != CatalogGroupKind.TREE
                || group.getStatus() != CatalogStatus.ACTIVE) {
            return List.of();
        }
        return catalogQueryService.getPublicDescendants(nodeId, null, true, List.of())
                .stream()
                .map(CatalogDescendantNodeResponse::id)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<UUID> findLeafIds(String groupCode, Collection<UUID> refItemIds) {
        String normGroup = CatalogNormalizer.normalizeCode(groupCode);
        if (normGroup == null) {
            return List.of();
        }
        CatalogGroup group = catalogGroupRepository.findByCodeNormalized(normGroup).orElse(null);
        if (group == null
                || group.getKind() != CatalogGroupKind.TREE
                || group.getStatus() != CatalogStatus.ACTIVE) {
            return List.of();
        }
        return catalogQueryService.findActiveLeafIds(group, refItemIds);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, List<CatalogNode>> ancestry(Collection<UUID> nodeIds) {
        if (nodeIds == null || nodeIds.isEmpty()) {
            return Map.of();
        }
        Set<UUID> requested = new LinkedHashSet<>();
        for (UUID id : nodeIds) {
            if (id != null) {
                requested.add(id);
            }
        }
        if (requested.isEmpty()) {
            return Map.of();
        }

        UUID[] requestedArray = requested.toArray(UUID[]::new);
        Map<UUID, List<UUID>> pathIdsByNode = new LinkedHashMap<>();
        Set<UUID> allNodeIds = new LinkedHashSet<>();

        jdbcTemplate.query(
                "SELECT id, path FROM catalog.catalog_item WHERE id = ANY(?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", requestedArray)),
                rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    String path = rs.getString("path");
                    List<UUID> segments = parsePathIds(path);
                    if (segments.isEmpty()) {
                        segments = List.of(id);
                    }
                    pathIdsByNode.put(id, segments);
                    allNodeIds.addAll(segments);
                });

        if (allNodeIds.isEmpty()) {
            return Map.of();
        }

        UUID[] allArray = allNodeIds.toArray(UUID[]::new);
        Map<UUID, CatalogNode> nodesById = new HashMap<>(allNodeIds.size() * 2);
        jdbcTemplate.query(
                "SELECT id, code, name_vi, name_en, depth FROM catalog.catalog_item WHERE id = ANY(?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", allArray)),
                rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    nodesById.put(
                            id,
                            new CatalogNode(
                                    id,
                                    rs.getString("code"),
                                    rs.getString("name_vi"),
                                    rs.getString("name_en"),
                                    rs.getShort("depth")));
                });

        Map<UUID, List<CatalogNode>> result = new LinkedHashMap<>(pathIdsByNode.size() * 2);
        for (Map.Entry<UUID, List<UUID>> entry : pathIdsByNode.entrySet()) {
            List<CatalogNode> chain = new ArrayList<>(entry.getValue().size());
            for (UUID segId : entry.getValue()) {
                CatalogNode node = nodesById.get(segId);
                if (node != null) {
                    chain.add(node);
                }
            }
            if (!chain.isEmpty()) {
                chain.sort(java.util.Comparator.comparingInt(CatalogNode::depth));
                result.put(entry.getKey(), List.copyOf(chain));
            }
        }
        return result;
    }

    private static List<UUID> parsePathIds(String path) {
        if (path == null || path.isBlank()) {
            return List.of();
        }
        String[] parts = path.split("/");
        List<UUID> ids = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (part.isBlank()) {
                continue;
            }
            try {
                ids.add(UUID.fromString(part.trim()));
            } catch (IllegalArgumentException ignored) {
                // Ignore non-UUID path segments if any
            }
        }
        return ids;
    }

    private static CatalogItemView toView(
            CatalogGroup group, CatalogItem item, CatalogStatus effectiveStatus) {
        return new CatalogItemView(
                item.getId(),
                item.getGroupId(),
                group.getCode(),
                item.getCode(),
                item.getCodeNormalized(),
                item.getValue(),
                item.getNameVi(),
                item.getNameEn(),
                item.getStatus(),
                effectiveStatus,
                item.isSystem(),
                item.getParentId(),
                item.getDepth(),
                item.getPath());
    }
}
