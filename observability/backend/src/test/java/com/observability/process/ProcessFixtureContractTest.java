package com.observability.process;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 夹具冻结自检：核对 docs/tests/observability/fixtures 下的字面期望与 SHA 是否与设计稿 §4.4 一致。
 *
 * <p>本测试不调用任何 SUT，也不判定 A03/A04 通过；它只防止夹具被实现输出回填、被人为改写，
 * 或把“缺失值”重新写成字面占位串。S/J 的业务语义确认与独立验收 owner 仍是 UNBOUND。
 */
@DisplayName("过程观测夹具冻结自检（非判据 PASS）")
class ProcessFixtureContractTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String FIXTURE_ROOT = "docs/tests/observability/fixtures";

    /** 设计稿 §4.4 禁止再用的缺失值占位串，按码点登记，避免把该字面串写进夹具字节。 */
    private static final String FORBIDDEN_ABSENT_LITERAL =
            new String(new char[]{26410, 25552, 20379});

    @Test
    @DisplayName("manifest 的 SHA-256 与字节数与实际夹具文件一致")
    void manifestMatchesFixtureBytes() throws Exception {
        JsonNode manifest = readJson(resolve(FIXTURE_ROOT + "/manifest.json"));
        assertThat(manifest.path("files")).hasSize(2);

        for (JsonNode file : manifest.path("files")) {
            Path actual = resolve(file.path("path").asText());
            assertThat(actual).exists();
            assertThat(sha256(actual)).isEqualTo(file.path("sha256").asText());
            assertThat(Files.size(actual)).isEqualTo(file.path("bytes").asLong());
        }
    }

    @Test
    @DisplayName("wealth 夹具：7 个变体 / 5 组，产品与规范化逐项等于 §4.4 字面")
    void wealthFixturesKeepLiteralExpectations() throws Exception {
        JsonNode root = readJson(resolve(FIXTURE_ROOT + "/wealth-fixtures.json"));

        assertThat(root.path("variant_count").asInt()).isEqualTo(7);
        assertThat(root.path("group_count").asInt()).isEqualTo(5);

        List<String> ids = new ArrayList<>();
        Set<String> groups = new LinkedHashSet<>();
        Map<String, List<String>> productsById = new LinkedHashMap<>();
        for (JsonNode variant : root.path("variants")) {
            ids.add(variant.path("id").asText());
            groups.add(variant.path("group").asText());
            productsById.put(variant.path("id").asText(),
                    toList(variant.path("expected").path("products")));
        }
        assertThat(ids).containsExactly("S01", "S02", "S03-null", "S03-missing", "S03-empty", "S04", "S05");
        assertThat(groups).containsExactly("S01", "S02", "S03", "S04", "S05");

        assertThat(productsById.get("S01")).containsExactly("科技成长基金");
        assertThat(productsById.get("S02")).containsExactly("安心宝定期");
        assertThat(productsById.get("S03-null"))
                .containsExactly("稳利宝稳健版", "汇添富稳健债券", "优选理财组合A");
        assertThat(productsById.get("S03-missing"))
                .containsExactly("稳利宝稳健版", "汇添富稳健债券", "优选理财组合A");
        assertThat(productsById.get("S03-empty"))
                .containsExactly("稳利宝稳健版", "汇添富稳健债券", "优选理财组合A");
        assertThat(productsById.get("S04")).isEmpty();
        assertThat(productsById.get("S05")).containsExactly("成长优选基金");

        Map<String, String[]> normalized = new LinkedHashMap<>();
        for (JsonNode variant : root.path("variants")) {
            JsonNode n = variant.path("expected").path("normalized");
            normalized.put(variant.path("id").asText(), new String[]{
                    n.path("riskLevel").asText(), n.path("productType").asText(), n.path("focusArea").asText()});
            assertThat(variant.path("expected").path("count").asInt())
                    .isEqualTo(variant.path("expected").path("products").size());
        }
        assertThat(normalized.get("S01")).containsExactly("激进", "基金", "科技");
        assertThat(normalized.get("S02")).containsExactly("保守", "理财", "全部");
        assertThat(normalized.get("S03-null")).containsExactly("稳健", "全部", "全部");
        assertThat(normalized.get("S03-missing")).containsExactly("稳健", "全部", "全部");
        assertThat(normalized.get("S03-empty")).containsExactly("稳健", "全部", "全部");
        assertThat(normalized.get("S04")).containsExactly("稳健", "基金", "医疗");
        assertThat(normalized.get("S05")).containsExactly("激进", "基金", "全部");
    }

    @Test
    @DisplayName("S03 三个变体：null / 缺失键 / 空串在编码上必须彼此不同")
    void s03VariantsKeepDistinctEncodings() throws Exception {
        JsonNode root = readJson(resolve(FIXTURE_ROOT + "/wealth-fixtures.json"));
        Map<String, JsonNode> inputs = new LinkedHashMap<>();
        for (JsonNode variant : root.path("variants")) {
            inputs.put(variant.path("id").asText(), variant.path("input"));
        }

        JsonNode fromNull = inputs.get("S03-null");
        assertThat(fromNull.has("riskLevel")).isTrue();
        assertThat(fromNull.get("riskLevel").isNull()).isTrue();
        assertThat(fromNull.get("productType").isNull()).isTrue();
        assertThat(fromNull.get("focusArea").isNull()).isTrue();

        JsonNode fromMissing = inputs.get("S03-missing");
        assertThat(fromMissing.size()).isZero();
        assertThat(fromMissing.has("riskLevel")).isFalse();

        JsonNode fromEmpty = inputs.get("S03-empty");
        assertThat(fromEmpty.get("riskLevel").asText()).isEmpty();
        assertThat(fromEmpty.get("productType").asText()).isEmpty();
        assertThat(fromEmpty.get("focusArea").asText()).isEmpty();
    }

    @Test
    @DisplayName("forbidden_products 等于“其它行产品标签全集去掉本行”，S04 禁止任一追加")
    void forbiddenProductsFollowTheContractRule() throws Exception {
        JsonNode root = readJson(resolve(FIXTURE_ROOT + "/wealth-fixtures.json"));

        Set<String> allLabels = new LinkedHashSet<>();
        for (JsonNode variant : root.path("variants")) {
            allLabels.addAll(toList(variant.path("expected").path("products")));
        }
        assertThat(allLabels).hasSize(6);

        for (JsonNode variant : root.path("variants")) {
            Set<String> own = new LinkedHashSet<>(toList(variant.path("expected").path("products")));
            Set<String> forbidden = new LinkedHashSet<>(toList(variant.path("expected").path("forbidden_products")));
            Set<String> expectedForbidden = new LinkedHashSet<>(allLabels);
            expectedForbidden.removeAll(own);
            assertThat(forbidden)
                    .as("variant %s forbidden set", variant.path("id").asText())
                    .containsExactlyInAnyOrderElementsOf(expectedForbidden);
        }

        JsonNode s04 = findVariant(root, "S04");
        assertThat(toList(s04.path("expected").path("forbidden_products"))).hasSize(6);
    }

    @Test
    @DisplayName("缺失值不得用字面占位串：夹具字节与期望值均不含该码点序列")
    void absentValueIsNeverEncodedAsLiteralString() throws Exception {
        Path wealth = resolve(FIXTURE_ROOT + "/wealth-fixtures.json");
        String raw = Files.readString(wealth, StandardCharsets.UTF_8);
        assertThat(raw).doesNotContain(FORBIDDEN_ABSENT_LITERAL);

        JsonNode root = readJson(wealth);
        for (JsonNode variant : root.path("variants")) {
            assertThat(variant.toString()).doesNotContain(FORBIDDEN_ABSENT_LITERAL);
        }
        assertThat(root.path("absent_value_encoding").path("forbidden_literal_codepoints"))
                .hasSize(3);
    }

    @Test
    @DisplayName("jiuwen 夹具：固定目录与 J01-J06 期望逐项等于 §4.4 字面")
    void jiuwenFixturesKeepLiteralExpectations() throws Exception {
        JsonNode root = readJson(resolve(FIXTURE_ROOT + "/jiuwen-fixtures.json"));
        assertThat(root.path("variants")).hasSize(6);

        JsonNode catalog = root.path("fixed_catalog_contract");
        assertThat(toList(catalog, "product")).containsExactly("稳盈90天", "进取180天");
        assertThat(toList(catalog, "risk")).containsExactly("R2", "R3");
        assertThat(toList(catalog, "annualRate")).containsExactly("2.8%", "3.6%");

        JsonNode j01 = findVariant(root, "J01").path("expected");
        assertThat(j01.path("status").asText()).isEqualTo("SUPPORT");
        assertThat(toList(j01.path("matched"))).containsExactly("稳盈90天");
        assertThat(toList(j01.path("not_matched"))).containsExactly("进取180天");

        JsonNode j02 = findVariant(root, "J02").path("expected");
        assertThat(toList(j02.path("matched"))).containsExactly("进取180天");
        assertThat(toList(j02.path("not_matched"))).containsExactly("稳盈90天");

        JsonNode j03 = findVariant(root, "J03").path("expected");
        assertThat(j03.path("normalized_risk").asText()).isEqualTo("R2");
        assertThat(j03.path("same_as").asText()).isEqualTo("J01");

        JsonNode j04 = findVariant(root, "J04").path("expected");
        assertThat(j04.path("status").asText()).isEqualTo("UNSUPPORTED");
        assertThat(j04.path("executed_nodes")).isEmpty();
        assertThat(j04.path("matched")).isEmpty();

        JsonNode j05 = findVariant(root, "J05");
        JsonNode j05Catalog = j05.path("input").path("catalog");
        assertThat(toList(j05Catalog, "product")).containsExactly("A", "B", "C");
        assertThat(toList(j05Catalog, "risk")).containsExactly("R2", "R3", "R2");
        assertThat(toList(j05Catalog, "annualRate")).containsExactly("1%", "2%", "3%");
        assertThat(toList(j05.path("expected").path("per_product")))
                .containsExactly("MATCHED", "NOT_MATCHED", "MATCHED");

        JsonNode j06 = findVariant(root, "J06").path("expected");
        assertThat(j06.path("input_count").asInt()).isZero();
        assertThat(j06.path("output_count").asInt()).isZero();
        assertThat(j06.path("per_product")).isEmpty();
    }

    // ---- helpers ----

    private static JsonNode readJson(Path path) throws IOException {
        return MAPPER.readTree(Files.readString(path, StandardCharsets.UTF_8));
    }

    private static JsonNode findVariant(JsonNode root, String id) {
        for (JsonNode variant : root.path("variants")) {
            if (id.equals(variant.path("id").asText())) {
                return variant;
            }
        }
        throw new AssertionError("fixture variant not found: " + id);
    }

    private static List<String> toList(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asText()));
        return values;
    }

    private static List<String> toList(JsonNode array, String field) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.path(field).asText()));
        return values;
    }

    private static String sha256(Path path) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(path));
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }

    /** 从模块目录向上有限层查找仓库相对路径，避免依赖固定工作目录。 */
    private static Path resolve(String repoRelative) {
        Path current = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 4 && current != null; depth++) {
            Path candidate = current.resolve(repoRelative);
            if (Files.exists(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("fixture not found from working dir: " + repoRelative);
    }
}
