package vn.unicom.thi360.exam.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;

class ExamVersionSnapshotTest {
    private static final String GOLDEN_LEGACY_RESOLVED_QUOTAS =
            "{\"legacy-sec\":{\"9\":{\"answerQuotas\":null,\"matrix\":null,\"blocks\":{\"essay-omitted\":{\"cells\":[],\"byGrade\":[],\"byDifficulty\":[{\"code\":\"VD\",\"value\":2}],\"byCompetency\":[]},\"sc-rest\":{\"cells\":[],\"byGrade\":[],\"byDifficulty\":[{\"code\":\"NB\",\"value\":7}],\"byCompetency\":[]}}}},\"opt1:blocks\":{\"3\":{\"answerQuotas\":null,\"matrix\":null,\"blocks\":{\"direct-b\":{\"cells\":[],\"byGrade\":[],\"byDifficulty\":[{\"code\":\"NB\",\"value\":3}],\"byCompetency\":[]}}}}}";

    @Test
    void choiceCountsResolveEachPossibleSubjectQuotaWithoutChangingTheStructure() throws Exception {
        var mapper = new ObjectMapper();
        var structure = mapper.readTree("""
                {"parts":[{"options":[{"id":"choice","countsByPick":[17,17,16],"sections":[{"id":"history",
                "subjectCode":"HISTORY", "questionCount":null,
                "knowledgeScope":{"mode":"ANY","ids":["history-node"]},
                "answerQuotas":{"unit":"PERCENT","items":[{"answerType":"SINGLE_CHOICE","value":60},
                {"answerType":"SHORT_ANSWER","value":40}]},
                "blocks":[{"id":"remaining","questionCount":null}]}]}]}]}
                """);
        var snapshot = new ExamVersionSnapshot(mapper).resolvedQuotas(structure, Set.of("choice"), null);
        assertThat(snapshot.at("/history/16/answerQuotas/0/value").intValue()).isEqualTo(10);
        assertThat(snapshot.at("/history/16/answerQuotas/1/value").intValue()).isEqualTo(6);
        assertThat(snapshot.at("/history/17/answerQuotas/0/value").intValue()).isEqualTo(10);
        assertThat(snapshot.at("/history/17/answerQuotas/1/value").intValue()).isEqualTo(7);
        assertThat(structure.at("/parts/0/options/0/countsByPick/0").intValue()).isEqualTo(17);
        assertThat(structure.at("/parts/0/options/0/sections/0/knowledgeScope/ids/0").asText()).isEqualTo("history-node");
    }

    @Test
    void resolvesSelectedOptionBlocksAndLeavesInvalidUnselectedQuotaUntouched() throws Exception {
        var mapper = new ObjectMapper();
        var structure = mapper.readTree("""
                {"parts":[{"options":[
                  {"id":"good","blocks":[{"id":"b","questionCount":2,"matrix":{"unit":"PERCENT",
                    "byGrade":[{"grade":"A","value":50},{"grade":"B","value":50}]}}]},
                  {"id":"bad","sections":[{"id":"bad-section","questionCount":1,
                    "answerQuotas":{"unit":"COUNT","items":[{"value":2147483648}]}}]}]}]}
                """);
        var snapshot = new ExamVersionSnapshot(mapper).resolvedQuotas(structure, Set.of("good"), null);
        assertThat(snapshot.at("/good:blocks/2/blocks/b/byGrade/0/value").intValue()).isEqualTo(1);
        assertThat(snapshot.at("/good:blocks/2/blocks/b/byGrade/1/value").intValue()).isEqualTo(1);
        assertThat(snapshot.has("bad-section")).isFalse();
        assertThat(structure.at("/parts/0/options/0/blocks/0/matrix/byGrade/0/value").intValue()).isEqualTo(50);
        assertThat(structure.at("/parts/0/options/1/sections/0/answerQuotas/items/0/value").longValue())
                .isEqualTo(2147483648L);
    }

    @Test
    void partTotalsUseSelectedSubjectChoiceAndTrimOneQuestion() throws Exception {
        var mapper = new ObjectMapper();
        var structure = mapper.readTree("""
                {"parts":[{"id":"fixed","durationMinutes":10,"sections":[{"id":"a"}]},
                  {"id":"choice-part","durationMinutes":20,"options":[{"id":"choice","countsByPick":[17,17,16],
                    "sections":[{"id":"s1"},{"id":"s2"},{"id":"s3"}]}]}]}
                """);
        var check = mapper.readTree("{\"paths\":[{\"pathId\":\"choice\"}]}");
        var witness = mapper.readTree("""
                [{"path":{"chosen":[{"optionId":"choice"}],
                  "sections":[{"sectionId":"a","questionCount":1,"groups":[
                    {"kind":"SINGLE","questionCount":1,"requiredPointsPerUnit":2}]}],
                  "picks":[[{"optionId":"choice","counts":[17,17,17],"sections":[
                    {"sectionId":"s1","choiceGroup":"NATURAL","groups":[{"kind":"SINGLE","questionCount":null,"requiredPointsPerUnit":1}]},
                    {"sectionId":"s2","choiceGroup":"NATURAL","groups":[{"kind":"SINGLE","questionCount":null,"requiredPointsPerUnit":1}]},
                    {"sectionId":"s3","choiceGroup":"SOCIAL","groups":[{"kind":"SINGLE","questionCount":null,"requiredPointsPerUnit":1}]}
                  ]}]]}}]
                """);
        var result = new ExamVersionSnapshot(mapper).parts(structure, check, witness, Set.of("choice"), "PER_PART", null);
        assertThat(result.at("/parts/0/paths/0/questionCount").asInt()).isEqualTo(1);
        assertThat(result.at("/parts/0/paths/0/maxPoints").decimalValue()).isEqualByComparingTo("2");
        assertThat(result.at("/parts/0/paths/0/durationMinutes").asInt()).isEqualTo(10);
        assertThat(result.at("/parts/1/paths/0/questionCount").asInt()).isEqualTo(50);
        assertThat(result.at("/parts/1/paths/0/maxPoints").decimalValue()).isEqualByComparingTo("50");
        assertThat(result.at("/parts/1/paths/0/durationMinutes").asInt()).isEqualTo(20);
    }

    @Test
    void percentRowsResolveBlockMatrixPerCellAndFollowRowOrder() throws Exception {
        var mapper = new ObjectMapper();
        var singleCell = mapper.readTree("""
                {"parts":[{"sections":[{"id":"toan","subjectCode":"TOAN","questionCount":9,"blocks":[
                  {"id":"a","questionType":"SINGLE_CHOICE","questionPercent":50,
                   "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":100}]}},
                  {"id":"b","questionType":"SINGLE_CHOICE","questionPercent":50,
                   "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":100}]}}
                ]}]}]}
                """);
        var singleResolved = resolveQuotas(new ExamVersionSnapshot(mapper), singleCell, Set.of("default"), tsaRules());
        assertThat(singleResolved.at("/toan/9/blocks/a/byDifficulty/0/value").intValue()).isEqualTo(5);
        assertThat(singleResolved.at("/toan/9/blocks/b/byDifficulty/0/value").intValue()).isEqualTo(4);

        var split = mapper.readTree("""
                {"parts":[{"sections":[{"id":"toan","subjectCode":"TOAN","questionCount":9,"blocks":[
                  {"id":"a","questionType":"SINGLE_CHOICE","questionPercent":50,
                   "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":33.3},{"code":"TH","value":66.7}]}},
                  {"id":"b","questionType":"SINGLE_CHOICE","questionPercent":50,
                   "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":33.3},{"code":"TH","value":66.7}]}}
                ]}]}]}
                """);
        var splitResolved = resolveQuotas(new ExamVersionSnapshot(mapper), split, Set.of("default"), tsaRules());
        assertThat(splitResolved.at("/toan/9/blocks/a/byDifficulty/0/value").intValue()).isEqualTo(2);
        assertThat(splitResolved.at("/toan/9/blocks/a/byDifficulty/1/value").intValue()).isEqualTo(3);
        assertThat(splitResolved.at("/toan/9/blocks/b/byDifficulty/0/value").intValue()).isEqualTo(1);
        assertThat(splitResolved.at("/toan/9/blocks/b/byDifficulty/1/value").intValue()).isEqualTo(3);

        var swapped = mapper.readTree("""
                {"parts":[{"sections":[{"id":"toan","subjectCode":"TOAN","questionCount":9,"blocks":[
                  {"id":"b","questionType":"SINGLE_CHOICE","questionPercent":50,
                   "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":33.3},{"code":"TH","value":66.7}]}},
                  {"id":"a","questionType":"SINGLE_CHOICE","questionPercent":50,
                   "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":33.3},{"code":"TH","value":66.7}]}}
                ]}]}]}
                """);
        var swappedResolved = resolveQuotas(new ExamVersionSnapshot(mapper), swapped, Set.of("default"), tsaRules());
        assertThat(swappedResolved.at("/toan/9/blocks/b/byDifficulty/0/value").intValue()).isEqualTo(2);
        assertThat(swappedResolved.at("/toan/9/blocks/b/byDifficulty/1/value").intValue()).isEqualTo(3);
        assertThat(swappedResolved.at("/toan/9/blocks/a/byDifficulty/0/value").intValue()).isEqualTo(1);
        assertThat(swappedResolved.at("/toan/9/blocks/a/byDifficulty/1/value").intValue()).isEqualTo(3);
    }

    @Test
    void decimalPercentSectionMatrixResolvesPerCellForFortyAndThirty() throws Exception {
        var mapper = new ObjectMapper();
        var forty = mapper.readTree("""
                {"parts":[{"sections":[{"id":"toan","subjectCode":"TOAN","questionCount":40,
                  "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[
                    {"code":"NB","value":10},{"code":"TH","value":42.5},{"code":"VD","value":35},{"code":"VDC","value":12.5}
                  ]},
                  "blocks":[{"id":"b","questionType":"SINGLE_CHOICE","questionCount":40}]
                }]}]}
                """);
        var fortyResolved = resolveQuotas(new ExamVersionSnapshot(mapper), forty, Set.of("default"), tsaRules());
        assertThat(fortyResolved.at("/toan/40/matrix/byDifficulty/0/value").intValue()).isEqualTo(4);
        assertThat(fortyResolved.at("/toan/40/matrix/byDifficulty/1/value").intValue()).isEqualTo(17);
        assertThat(fortyResolved.at("/toan/40/matrix/byDifficulty/2/value").intValue()).isEqualTo(14);
        assertThat(fortyResolved.at("/toan/40/matrix/byDifficulty/3/value").intValue()).isEqualTo(5);

        var thirty = mapper.readTree("""
                {"parts":[{"sections":[{"id":"toan","subjectCode":"TOAN","questionCount":30,
                  "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[
                    {"code":"NB","value":10},{"code":"TH","value":42.5},{"code":"VD","value":35},{"code":"VDC","value":12.5}
                  ]},
                  "blocks":[{"id":"b","questionType":"SINGLE_CHOICE","questionCount":30}]
                }]}]}
                """);
        var thirtyResolved = resolveQuotas(new ExamVersionSnapshot(mapper), thirty, Set.of("default"), tsaRules());
        assertThat(thirtyResolved.at("/toan/30/matrix/byDifficulty/0/value").intValue()).isEqualTo(3);
        assertThat(thirtyResolved.at("/toan/30/matrix/byDifficulty/1/value").intValue()).isEqualTo(13);
        assertThat(thirtyResolved.at("/toan/30/matrix/byDifficulty/2/value").intValue()).isEqualTo(10);
        assertThat(thirtyResolved.at("/toan/30/matrix/byDifficulty/3/value").intValue()).isEqualTo(4);
    }

    @Test
    void mixedAnswerQuotasResolveWithLargestRemainderAndKeepOperators() throws Exception {
        var mapper = new ObjectMapper();
        var twoItems = mapper.readTree("""
                {"parts":[{"sections":[{"id":"hoa","subjectCode":"HOA","questionCount":13,
                  "answerQuotas":{"unit":"PERCENT","items":[
                    {"answerType":"SINGLE_CHOICE","value":50},
                    {"answerType":"SHORT_ANSWER","value":10,"operator":"AT_LEAST","answerFormats":["INTEGER","DECIMAL","FRACTION"]}
                  ]},
                  "blocks":[{"id":"b","questionType":"QUESTION_SET","questionCount":13}]
                }]}]}
                """);
        var twoResolved = resolveQuotas(new ExamVersionSnapshot(mapper), twoItems, Set.of("default"), tsaRules());
        assertThat(twoResolved.at("/hoa/13/answerQuotas/0/value").intValue()).isEqualTo(7);
        assertThat(twoResolved.at("/hoa/13/answerQuotas/0").has("operator")).isFalse();
        assertThat(twoResolved.at("/hoa/13/answerQuotas/1/value").intValue()).isEqualTo(2);
        assertThat(twoResolved.at("/hoa/13/answerQuotas/1/operator").asText()).isEqualTo("AT_LEAST");
        assertThat(twoResolved.at("/hoa/13/answerQuotas/1/answerFormats").toString())
                .isEqualTo("[\"INTEGER\",\"DECIMAL\",\"FRACTION\"]");

        var threeItems = mapper.readTree("""
                {"parts":[{"sections":[{"id":"hoa","subjectCode":"HOA","questionCount":13,
                  "answerQuotas":{"unit":"PERCENT","items":[
                    {"answerType":"SINGLE_CHOICE","value":35},
                    {"answerType":"TRUE_FALSE","value":35},
                    {"answerType":"SHORT_ANSWER","value":10,"operator":"AT_LEAST","answerFormats":["INTEGER","DECIMAL","FRACTION"]}
                  ]},
                  "blocks":[{"id":"b","questionType":"QUESTION_SET","questionCount":13}]
                }]}]}
                """);
        var threeResolved = resolveQuotas(new ExamVersionSnapshot(mapper), threeItems, Set.of("default"), tsaRules());
        assertThat(threeResolved.at("/hoa/13/answerQuotas/0/value").intValue()).isEqualTo(5);
        assertThat(threeResolved.at("/hoa/13/answerQuotas/0").has("operator")).isFalse();
        assertThat(threeResolved.at("/hoa/13/answerQuotas/1/value").intValue()).isEqualTo(4);
        assertThat(threeResolved.at("/hoa/13/answerQuotas/1").has("operator")).isFalse();
        assertThat(threeResolved.at("/hoa/13/answerQuotas/2/value").intValue()).isEqualTo(2);
        assertThat(threeResolved.at("/hoa/13/answerQuotas/2/operator").asText()).isEqualTo("AT_LEAST");

        var swapped = mapper.readTree("""
                {"parts":[{"sections":[{"id":"hoa","subjectCode":"HOA","questionCount":13,
                  "answerQuotas":{"unit":"PERCENT","items":[
                    {"answerType":"TRUE_FALSE","value":35},
                    {"answerType":"SINGLE_CHOICE","value":35},
                    {"answerType":"SHORT_ANSWER","value":10,"operator":"AT_LEAST","answerFormats":["INTEGER","DECIMAL","FRACTION"]}
                  ]},
                  "blocks":[{"id":"b","questionType":"QUESTION_SET","questionCount":13}]
                }]}]}
                """);
        var swappedResolved = resolveQuotas(new ExamVersionSnapshot(mapper), swapped, Set.of("default"), tsaRules());
        assertThat(swappedResolved.at("/hoa/13/answerQuotas/0/value").intValue()).isEqualTo(5);
        assertThat(swappedResolved.at("/hoa/13/answerQuotas/1/value").intValue()).isEqualTo(4);
        assertThat(swappedResolved.at("/hoa/13/answerQuotas/2/value").intValue()).isEqualTo(2);
        assertThat(swappedResolved.at("/hoa/13/answerQuotas/2/operator").asText()).isEqualTo("AT_LEAST");
    }

    @Test
    void legacySectionWithOmittedGroupAndDirectOptionBlocksMatchesBaseGolden() throws Exception {
        var mapper = new ObjectMapper();
        var structure = mapper.readTree("""
                {"parts":[
                  {"id":"p-fixed","sections":[
                    {"id":"legacy-sec","subjectCode":"VAN","questionCount":9,"blocks":[
                      {"id":"essay-omitted","questionType":"ESSAY","questionCount":2,"omitted":true,
                       "matrix":{"mode":"SEPARATE","unit":"COUNT","byDifficulty":[{"code":"VD","value":2}]}},
                      {"id":"sc-rest","questionType":"SINGLE_CHOICE",
                       "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":100}]}}
                    ]}
                  ]},
                  {"id":"p-choice","participation":{"mode":"CHOICE","choose":1},"options":[
                    {"id":"opt1","kind":"SUBJECT","code":"EN","blocks":[
                      {"id":"direct-b","questionType":"SINGLE_CHOICE","questionCount":3,
                       "matrix":{"mode":"SEPARATE","unit":"PERCENT","byDifficulty":[{"code":"NB","value":100}]}}
                    ]}
                  ]}
                ]}
                """);
        var resolved = new ExamVersionSnapshot(mapper).resolvedQuotas(structure, Set.of("opt1"), null);
        assertThat(resolved.toString()).isEqualTo(GOLDEN_LEGACY_RESOLVED_QUOTAS);
        assertThat(resolved.at("/legacy-sec/9/blocks/sc-rest/byDifficulty/0/value").intValue()).isEqualTo(7);
        assertThat(resolved.at("/legacy-sec/9/blocks/essay-omitted/byDifficulty/0/value").intValue()).isEqualTo(2);
        assertThat(resolved.at("/opt1:blocks/3/blocks/direct-b/byDifficulty/0/value").intValue()).isEqualTo(3);
    }

    private static ExamKindStructureRules tsaRules() {
        return new ExamKindStructureRules(60, 20, 1, null, null, false, false, null, null, true, null);
    }

    private static JsonNode resolveQuotas(ExamVersionSnapshot snapshot, JsonNode document, Set<String> selectedPaths,
            ExamKindStructureRules rules) {
        try {
            var method = ExamVersionSnapshot.class.getDeclaredMethod("resolvedQuotas",
                    JsonNode.class, Set.class, ExamKindStructureRules.class);
            method.setAccessible(true);
            return (JsonNode) method.invoke(snapshot, document, selectedPaths, rules);
        } catch (NoSuchMethodException ex) {
            return snapshot.resolvedQuotas(document, selectedPaths, null);
        } catch (ReflectiveOperationException ex) {
            if (ex.getCause() instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(ex);
        }
    }
}
