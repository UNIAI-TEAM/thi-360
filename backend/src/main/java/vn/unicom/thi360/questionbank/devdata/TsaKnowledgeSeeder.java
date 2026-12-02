package vn.unicom.thi360.questionbank.devdata;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Seeds the TSA MAPID KNOWLEDGE tree and its SUBJECT references for dev/e2e (and isolated DS test
 * databases) inside {@link PublishedQuestionPoolBuilder}. Running here instead of {@code db/devdata}
 * keeps the default test-profile database free of these codes so existing template/MAPID ITs stay
 * isolated, and short-circuits with zero writes on rerun so {@code catalog.catalog_revision} stays
 * unchanged.
 */
final class TsaKnowledgeSeeder {

    static final UUID KNOWLEDGE_GROUP_ID = UUID.fromString("00000000-0000-7000-8100-000000000009");
    static final UUID SUBJECT_GROUP_ID = UUID.fromString("00000000-0000-7000-8100-000000000002");

    record RootNode(int ordinal, UUID id, String code, String nameVi, String nameEn, String subjectCode) {
    }

    record ChildNode(UUID id, String parentCode, String code, String nameVi, String nameEn, int displayOrder) {
    }

    private record ExistingItem(UUID id, int depth, String path) {
    }

    private record ItemRef(UUID itemId, UUID refItemId) {
    }

    private static final List<RootNode> ROOTS = List.of(
            root(1, "0001", "0D7", "Bất phương trình bậc hai một ẩn", "Quadratic inequalities in one variable", "TOAN"),
            root(2, "0002", "0H4", "Hệ thức lượng trong tam giác", "Trigonometric relations in triangles", "TOAN"),
            root(3, "0003", "0H5", "Véctơ", "Vectors", "TOAN"),
            root(4, "0004", "0H9", "Phương pháp toạ độ trong mặt phẳng Oxy", "Coordinate geometry in the Oxy plane", "TOAN"),
            root(5, "0005", "0D8", "Đại số tổ hợp", "Combinatorics", "TOAN"),
            root(6, "0006", "1D1", "Hàm số lượng giác và phương trình lượng giác", "Trigonometric functions and equations", "TOAN"),
            root(7, "0007", "1D2", "Dãy số. Cấp số cộng. Cấp số nhân", "Sequences, arithmetic and geometric progressions", "TOAN"),
            root(8, "0008", "1D3", "Giới hạn. Hàm số liên tục", "Limits and continuous functions", "TOAN"),
            root(9, "0009", "1D6", "Hàm số mũ và hàm số lôgarít", "Exponential and logarithmic functions", "TOAN"),
            root(10, "0010", "1D7", "Đạo hàm", "Derivatives", "TOAN"),
            root(11, "0011", "1H8", "Quan hệ vuông góc trong không gian", "Perpendicular relations in space", "TOAN"),
            root(12, "0012", "1D5", "Các số đặc trưng đo xu thế trung tâm cho mẫu số liệu ghép nhóm", "Measures of central tendency for grouped data", "TOAN"),
            root(13, "0013", "1D9", "Xác suất", "Probability", "TOAN"),
            root(14, "0014", "2D1", "Ứng dụng đạo hàm để khảo sát hàm số", "Applications of derivatives to function investigation", "TOAN"),
            root(15, "0015", "2D4", "Nguyên hàm, tích phân và ứng dụng", "Antiderivatives, integrals and applications", "TOAN"),
            root(16, "0016", "2H2", "Tọa độ của véc-tơ trong không gian", "Vector coordinates in space", "TOAN"),
            root(17, "0017", "2H5", "Phương trình mặt phẳng, đường thẳng, mặt cầu trong không gian Oxyz", "Planes, lines and spheres in Oxyz space", "TOAN"),
            root(18, "0018", "2D3", "Các số đặc trưng đo mức độ phân tán cho mẫu số liệu ghép nhóm", "Measures of dispersion for grouped data", "TOAN"),
            root(19, "0019", "TOAN12-152", "Xác suất có điều kiện", "Conditional probability", "TOAN"),
            root(20, "0020", "TOAN12-213", "Tư duy logic", "Logical reasoning", "TOAN"),
            root(21, "0021", "TOAN12-13145", "Bài toán số học, tư duy", "Arithmetic and reasoning problems", "TOAN"),
            root(22, "0022", "TOAN12-204", "Ứng dụng toán học để giải quyết 1 số bài toán tối ưu", "Applied mathematical optimization", "TOAN"),
            root(23, "0023", "DS-TSA-HAM-SO", "Hàm số", "Functions", "TOAN"),
            root(24, "0024", "VAN12-13282", "ĐGTD Bách Khoa", "HUST Thinking Skills Assessment", "VAN"),
            root(25, "0025", "LY10-3994", "Động học", "Kinematics", "LY"),
            root(26, "0026", "LY10-4040", "Động lực học", "Dynamics", "LY"),
            root(27, "0027", "LY10-4086", "Công, năng lượng, công suất", "Work, energy and power", "LY"),
            root(28, "0028", "LY10-4104", "Động lượng", "Momentum", "LY"),
            root(29, "0029", "LY11-2342", "Dao động", "Oscillations", "LY"),
            root(30, "0030", "LY11-2381", "Sóng", "Waves", "LY"),
            root(31, "0031", "LY11-2413", "Điện trường", "Electric fields", "LY"),
            root(32, "0032", "LY11-2449", "Dòng điện. Mạch điện", "Electric current and circuits", "LY"),
            root(33, "0033", "LY12-834", "Vật lí nhiệt", "Thermal physics", "LY"),
            root(34, "0034", "LY12-851", "Khí lí tưởng", "Ideal gases", "LY"),
            root(35, "0035", "LY12-868", "Từ trường", "Magnetic fields", "LY"),
            root(36, "0036", "LY12-895", "Vật lí hạt nhân", "Nuclear physics", "LY"),
            root(37, "0037", "HOA10-12911", "Cấu tạo nguyên tử", "Atomic structure", "HOA"),
            root(38, "0038", "HOA10-12923", "Bảng tuần hoàn các nguyên tố hoá học", "Periodic table of elements", "HOA"),
            root(39, "0039", "HOA10-12959", "Năng lượng hoá học", "Chemical energy", "HOA"),
            root(40, "0040", "HOA10-12965", "Tốc độ phản ứng", "Reaction rate", "HOA"),
            root(41, "0041", "HOA11-2483", "Cân bằng hoá học", "Chemical equilibrium", "HOA"),
            root(42, "0042", "HOA11-2496", "Nitrogen - Sulfur", "Nitrogen and Sulfur", "HOA"),
            root(43, "0043", "HOA11-2534", "Đại cương về hoá học hữu cơ", "Introduction to organic chemistry", "HOA"),
            root(44, "0044", "HOA11-2552", "Hydrocarbon", "Hydrocarbons", "HOA"),
            root(45, "0045", "HOA11-2576", "Dẫn xuất halogen - Alcohol - Phenol", "Halogen derivatives, alcohols and phenols", "HOA"),
            root(46, "0046", "HOA11-2595", "Hợp chất carbonyl - Carboxylic acid", "Carbonyl compounds and carboxylic acids", "HOA"),
            root(47, "0047", "HOA12-943", "Ester - Lipid", "Esters and lipids", "HOA"),
            root(48, "0048", "HOA12-961", "Carbohydrate", "Carbohydrates", "HOA"),
            root(49, "0049", "HOA12-980", "Hợp chất chứa nitrogen", "Nitrogen-containing compounds", "HOA"),
            root(50, "0050", "HOA12-1003", "Polymer", "Polymers", "HOA"),
            root(51, "0051", "HOA12-1024", "Pin điện", "Galvanic cells", "HOA"),
            root(52, "0052", "HOA12-1033", "Điện phân", "Electrolysis", "HOA"),
            root(53, "0053", "HOA12-1040", "Đại cương về kim loại", "Introduction to metals", "HOA"),
            root(54, "0054", "SINH10-4223", "Cấu trúc của tế bào", "Cell structure", "SINH"),
            root(55, "0055", "SINH10-4237", "Trao đổi chất và chuyển hoá năng lượng trong tế bào", "Cellular metabolism and energy conversion", "SINH"),
            root(56, "0056", "SINH10-4256", "Sinh học vi sinh vật", "Microbiology", "SINH"),
            root(57, "0057", "SINH11-12819", "Trao đổi chất và chuyển hoá năng lượng", "Metabolism and energy conversion", "SINH"),
            root(58, "0058", "SINH11-12866", "Cảm ứng ở sinh vật", "Responsiveness in organisms", "SINH"),
            root(59, "0059", "SINH11-12882", "Sinh trưởng và phát triển ở sinh vật", "Growth and development in organisms", "SINH"),
            root(60, "0060", "SINH12-1144", "Di truyền phân tử", "Molecular genetics", "SINH"),
            root(61, "0061", "SINH12-1164", "Di truyền Nhiễm sắc thể", "Chromosomal inheritance", "SINH"),
            root(62, "0062", "SINH12-1197", "Di truyền quần thể", "Population genetics", "SINH"),
            root(63, "0063", "SINH12-1203", "Bằng chứng và các học thuyết tiến hoá", "Evidence and theories of evolution", "SINH"),
            root(64, "0064", "SINH12-1225", "Môi trường và quần thể sinh vật", "Environment and populations", "SINH"),
            root(65, "0065", "SINH12-1239", "Quần xã sinh vật và hệ sinh thái", "Communities and ecosystems", "SINH"));

    private static final List<ChildNode> CHILDREN = List.of(
            child("0066", "VAN12-13282", "VAN12-13283", "Văn bản khoa học – kỹ thuật", "Scientific and technical texts", 0),
            child("0067", "VAN12-13282", "VAN12-13284", "Văn bản văn học – báo chí", "Literary and journalistic texts", 1),
            child("0068", "VAN12-13282", "VAN12-13285", "Văn bản khoa học xã hội", "Social science texts", 2),
            child("0069", "DS-TSA-HAM-SO", "DS-TSA-HAM-SO-10", "Hàm số lớp 10", "Grade 10 Functions", 0),
            child("0070", "DS-TSA-HAM-SO", "DS-TSA-HAM-SO-11", "Hàm số lớp 11", "Grade 11 Functions", 1),
            child("0071", "DS-TSA-HAM-SO", "DS-TSA-HAM-SO-12", "Hàm số lớp 12", "Grade 12 Functions", 2));

    private TsaKnowledgeSeeder() {
    }

    static List<RootNode> roots() {
        return ROOTS;
    }

    static List<ChildNode> children() {
        return CHILDREN;
    }

    static int seed(JdbcTemplate jdbc) {
        Map<String, ExistingItem> byCode = new HashMap<>();
        Set<UUID> existingIds = new HashSet<>();
        loadExistingKnowledge(jdbc, byCode, existingIds);

        Map<String, UUID> subjectsByCode = loadSubjectsByCode(jdbc);
        Set<ItemRef> existingRefs = loadExistingRefs(jdbc);

        List<RootNode> missingRoots = new ArrayList<>();
        for (RootNode root : ROOTS) {
            if (!byCode.containsKey(norm(root.code())) && !existingIds.contains(root.id())) {
                missingRoots.add(root);
            }
        }
        List<ChildNode> missingChildren = new ArrayList<>();
        for (ChildNode child : CHILDREN) {
            if (!byCode.containsKey(norm(child.code())) && !existingIds.contains(child.id())) {
                missingChildren.add(child);
            }
        }

        if (missingRoots.isEmpty() && missingChildren.isEmpty()
                && findMissingRefs(byCode, subjectsByCode, existingRefs).isEmpty()) {
            return 0;
        }

        int insertedItems = 0;
        if (!missingRoots.isEmpty() || !missingChildren.isEmpty()) {
            Integer maxValue = jdbc.queryForObject(
                    "SELECT GREATEST(g.last_value, COALESCE((SELECT MAX(i.value) FROM catalog.catalog_item i "
                            + "WHERE i.group_id = g.id), 0)) FROM catalog.catalog_group g WHERE g.id = ?",
                    Integer.class, KNOWLEDGE_GROUP_ID);
            int nextValue = maxValue == null ? 0 : maxValue;

            if (!missingRoots.isEmpty()) {
                int[] rootCounts = insertRoots(jdbc, missingRoots, nextValue);
                insertedItems += sum(rootCounts);
                nextValue += missingRoots.size();
                byCode.clear();
                existingIds.clear();
                loadExistingKnowledge(jdbc, byCode, existingIds);
            }

            List<ChildNode> childrenToInsert = new ArrayList<>();
            for (ChildNode child : missingChildren) {
                if (byCode.containsKey(norm(child.parentCode()))) {
                    childrenToInsert.add(child);
                }
            }
            if (!childrenToInsert.isEmpty()) {
                int[] childCounts = insertChildren(jdbc, childrenToInsert, byCode, nextValue);
                insertedItems += sum(childCounts);
            }

            if (!missingRoots.isEmpty() || !childrenToInsert.isEmpty()) {
                jdbc.update(
                        "UPDATE catalog.catalog_group g SET last_value = GREATEST(g.last_value, "
                                + "COALESCE((SELECT MAX(i.value) FROM catalog.catalog_item i WHERE i.group_id = g.id), 0)) "
                                + "WHERE g.id = ?",
                        KNOWLEDGE_GROUP_ID);
            }
        }

        List<ItemRef> missingRefs = findMissingRefs(byCode, subjectsByCode, existingRefs);
        if (!missingRefs.isEmpty()) {
            insertRefs(jdbc, missingRefs);
        }
        return insertedItems;
    }

    private static void loadExistingKnowledge(
            JdbcTemplate jdbc, Map<String, ExistingItem> byCode, Set<UUID> existingIds) {
        jdbc.query(
                "SELECT id, code_normalized, depth, path FROM catalog.catalog_item WHERE group_id = ?",
                rs -> {
                    UUID id = rs.getObject("id", UUID.class);
                    existingIds.add(id);
                    byCode.put(rs.getString("code_normalized"),
                            new ExistingItem(id, rs.getInt("depth"), rs.getString("path")));
                },
                KNOWLEDGE_GROUP_ID);
    }

    private static Map<String, UUID> loadSubjectsByCode(JdbcTemplate jdbc) {
        Map<String, UUID> map = new HashMap<>();
        jdbc.query(
                "SELECT code_normalized, id FROM catalog.catalog_item WHERE group_id = ?",
                rs -> {
                    map.put(rs.getString("code_normalized"), rs.getObject("id", UUID.class));
                },
                SUBJECT_GROUP_ID);
        return map;
    }

    private static Set<ItemRef> loadExistingRefs(JdbcTemplate jdbc) {
        Set<ItemRef> refs = new HashSet<>();
        jdbc.query(
                "SELECT r.item_id, r.ref_item_id FROM catalog.catalog_item_ref r "
                        + "JOIN catalog.catalog_item i ON i.id = r.item_id WHERE i.group_id = ?",
                rs -> {
                    refs.add(new ItemRef(rs.getObject("item_id", UUID.class),
                            rs.getObject("ref_item_id", UUID.class)));
                },
                KNOWLEDGE_GROUP_ID);
        return refs;
    }

    private static List<ItemRef> findMissingRefs(
            Map<String, ExistingItem> byCode, Map<String, UUID> subjectsByCode, Set<ItemRef> existingRefs) {
        List<ItemRef> missing = new ArrayList<>();
        for (RootNode root : ROOTS) {
            ExistingItem item = byCode.get(norm(root.code()));
            UUID subjectId = subjectsByCode.get(norm(root.subjectCode()));
            if (item != null && subjectId != null) {
                ItemRef ref = new ItemRef(item.id(), subjectId);
                if (!existingRefs.contains(ref)) {
                    missing.add(ref);
                }
            }
        }
        return missing;
    }

    private static int[] insertRoots(JdbcTemplate jdbc, List<RootNode> roots, int baseValue) {
        String sql = "INSERT INTO catalog.catalog_item "
                + "(id, group_id, code, code_normalized, value, name_vi, name_en, description, "
                + "display_order, status, is_system, parent_id, depth, path) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, false, NULL, 1, ?) ON CONFLICT DO NOTHING";
        return jdbc.batchUpdate(sql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                RootNode root = roots.get(i);
                ps.setObject(1, root.id());
                ps.setObject(2, KNOWLEDGE_GROUP_ID);
                ps.setString(3, root.code());
                ps.setString(4, norm(root.code()));
                ps.setInt(5, baseValue + i + 1);
                ps.setString(6, root.nameVi());
                ps.setString(7, root.nameEn());
                ps.setString(8, "[MẪU] TSA MAPID " + root.code());
                ps.setInt(9, 99 + root.ordinal());
                ps.setString(10, "/" + root.id() + "/");
            }

            @Override
            public int getBatchSize() {
                return roots.size();
            }
        });
    }

    private static int[] insertChildren(
            JdbcTemplate jdbc, List<ChildNode> children, Map<String, ExistingItem> byCode, int baseValue) {
        String sql = "INSERT INTO catalog.catalog_item "
                + "(id, group_id, code, code_normalized, value, name_vi, name_en, description, "
                + "display_order, status, is_system, parent_id, depth, path) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, false, ?, ?, ?) ON CONFLICT DO NOTHING";
        return jdbc.batchUpdate(sql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ChildNode child = children.get(i);
                ExistingItem parent = byCode.get(norm(child.parentCode()));
                ps.setObject(1, child.id());
                ps.setObject(2, KNOWLEDGE_GROUP_ID);
                ps.setString(3, child.code());
                ps.setString(4, norm(child.code()));
                ps.setInt(5, baseValue + i + 1);
                ps.setString(6, child.nameVi());
                ps.setString(7, child.nameEn());
                ps.setString(8, "[MẪU] TSA MAPID " + child.code());
                ps.setInt(9, child.displayOrder());
                ps.setObject(10, parent.id());
                ps.setInt(11, parent.depth() + 1);
                ps.setString(12, parent.path() + child.id() + "/");
            }

            @Override
            public int getBatchSize() {
                return children.size();
            }
        });
    }

    private static void insertRefs(JdbcTemplate jdbc, List<ItemRef> refs) {
        String sql = "INSERT INTO catalog.catalog_item_ref (item_id, ref_item_id) "
                + "VALUES (?, ?) ON CONFLICT (item_id, ref_item_id) DO NOTHING";
        jdbc.batchUpdate(sql, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                ItemRef ref = refs.get(i);
                ps.setObject(1, ref.itemId());
                ps.setObject(2, ref.refItemId());
            }

            @Override
            public int getBatchSize() {
                return refs.size();
            }
        });
    }

    private static int sum(int[] counts) {
        int total = 0;
        for (int count : counts) {
            if (count > 0) {
                total += count;
            }
        }
        return total;
    }

    private static String norm(String code) {
        return code.toLowerCase(Locale.ROOT);
    }

    private static RootNode root(
            int ordinal, String idSuffix, String code, String nameVi, String nameEn, String subjectCode) {
        return new RootNode(
                ordinal,
                UUID.fromString("00000000-0000-7000-8a00-00000000" + idSuffix),
                code,
                nameVi,
                nameEn,
                subjectCode);
    }

    private static ChildNode child(
            String idSuffix, String parentCode, String code, String nameVi, String nameEn, int displayOrder) {
        return new ChildNode(
                UUID.fromString("00000000-0000-7000-8a00-00000000" + idSuffix),
                parentCode,
                code,
                nameVi,
                nameEn,
                displayOrder);
    }
}
