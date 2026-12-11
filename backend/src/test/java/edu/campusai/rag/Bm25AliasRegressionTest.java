package edu.campusai.rag;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Self-authored processor/register contrasts, not a sealed acceptance question. */
class Bm25AliasRegressionTest {
    private final Bm25Engine engine = new Bm25Engine(0.5);

    @Test
    void reviewedAliasWorksAcrossBothQueryAndSourceSpellings() {
        // In the old engine the abbreviation is absent from the Chinese source.
        // In the other direction, only one of three query terms matches.
        var chinese = List.of(doc("target", "中央处理器包含算术逻辑部件和寄存器。"));
        var abbreviated = List.of(doc("target", "CPU 包含算术逻辑部件和寄存器。"));
        assertThat(engine.search(chinese, "CPU 寄存器", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
        assertThat(engine.search(abbreviated, "中央处理器 寄存器", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
    }

    @Test
    void bothSpellingsAlsoWorkAtFullQueryCoverage() {
        var exact = new Bm25Engine(1.0);
        assertThat(exact.search(List.of(doc("target", "中央处理器寄存器")), "CPU 寄存器", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
        assertThat(exact.search(List.of(doc("target", "CPU 寄存器")), "中央处理器 寄存器", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
    }

    @Test
    void caseAndFullWidthNormalizationDoNotChangeTheAlias() {
        var chinese = List.of(doc("target", "中央处理器读取寄存器。"));
        for (String query : List.of("cpu 寄存器", "CpU 寄存器", "ＣＰＵ 寄存器")) {
            assertThat(engine.search(chinese, query, 3)).as(query)
                    .extracting(Bm25Engine.Hit::id).containsExactly("target");
        }
        assertThat(engine.search(List.of(doc("target", "Ｃｐｕ 读取寄存器。")), "中央处理器 寄存器", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("target");
    }

    @Test
    void otherProcessorNamesAreNotInferredToMeanCpu() {
        for (String source : List.of("图形处理器包含寄存器。", "处理器包含寄存器。", "GPU 包含寄存器。")) {
            for (String query : List.of("CPU 寄存器", "中央处理器 寄存器")) {
                assertThat(engine.search(List.of(doc("other", source)), query, 3))
                        .as("source %s / query %s", source, query).isEmpty();
            }
        }
    }

    @Test
    void unknownExplicitIdentifiersAndIdentifierSuffixesRemainMandatory() {
        var chinese = List.of(doc("target", "中央处理器包含寄存器。"));
        for (String identifier : List.of("GPU", "VCPU", "CPU2", "CPU-Z")) {
            assertThat(engine.search(chinese, identifier + " 寄存器", 3)).as(identifier).isEmpty();
        }
        for (String identifier : List.of("VCPU", "CPU2", "CPUX")) {
            assertThat(engine.search(List.of(doc("other", identifier + " 包含寄存器。")), "CPU 寄存器", 3))
                    .as(identifier).isEmpty();
        }
    }

    @Test
    void knownAliasDoesNotRemoveAnotherRequiredIdentifier() {
        var plain = doc("plain", "中央处理器包含寄存器并支持检查寄存器状态。");
        var specific = doc("specific", "中央处理器使用 ZetaProbe 检查寄存器状态。");
        assertThat(engine.search(List.of(plain), "CPU ZetaProbe 寄存器", 3)).isEmpty();
        assertThat(engine.search(List.of(plain, specific), "CPU ZetaProbe 寄存器", 3))
                .extracting(Bm25Engine.Hit::id).containsExactly("specific");
    }

    @Test
    void canonicalIdentifierRetainsTheOriginalMixedLanguageConstraints() {
        assertThat(engine.requiredIdentifiers("中央处理器")).containsExactly("cpu");
        assertThat(engine.requiredIdentifiers("cpu registers")).containsExactly("cpu");
        assertThat(engine.requiredIdentifiers("CPU READS REGISTERS")).containsExactly("cpu");
        assertThat(engine.requiredIdentifiers("中央处理器 zeta registers"))
                .containsExactlyInAnyOrder("cpu", "zeta", "registers");
        // U+337F expands into Han characters under the existing NFKC policy.
        assertThat(engine.requiredIdentifiers("㍿ zeta")).containsExactly("zeta");
        assertThat(engine.search(List.of(doc("other", "CPU uses registers.")),
                "中央处理器 zeta registers", 3)).isEmpty();
    }

    @Test
    void canonicalTermsHaveBoundariesAndDoNotAddExtraOccurrences() {
        assertThat(engine.tokenize("中央处理器CPU")).containsExactly("cpu", "cpu");
        assertThat(engine.tokenize("中央处理器寄存器"))
                .isEqualTo(engine.tokenize("CPU 寄存器"));
        var chinese = List.of(doc("target", "中央处理器 寄存器 寄存器"), doc("other", "缓存 内存"));
        var abbreviated = List.of(doc("target", "CPU 寄存器 寄存器"), doc("other", "缓存 内存"));
        // Normalization replaces a mention; it does not append a synonym token
        // and inflate term frequency, analyzed length, coverage or BM25 score.
        assertThat(engine.search(chinese, "CPU 寄存器", 3))
                .isEqualTo(engine.search(abbreviated, "CPU 寄存器", 3));
    }

    private static Bm25Engine.Document doc(String id, String text) {
        return new Bm25Engine.Document(id, text);
    }
}
