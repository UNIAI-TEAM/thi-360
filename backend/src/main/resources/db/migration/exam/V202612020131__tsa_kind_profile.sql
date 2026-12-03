-- T1 (UNI-2941, B1, R-1): thêm cột structure_rules vào hồ sơ kỳ thi và nạp hồ sơ mặc định của TSA.
ALTER TABLE exam.exam_kind_profile
    ADD COLUMN IF NOT EXISTS structure_rules jsonb;

INSERT INTO exam.exam_kind_profile
    (exam_item_id, scopes, template_by, timing, max_score, reference_max,
     practice_scoring, tf_scoring, mc_rule, revision)
SELECT i.id, '{FULL,PART,SUBJECT}'::text[], 'KIND', 'PER_PART', 100, NULL, 'RAW', NULL, NULL, 0
FROM catalog.catalog_item i
JOIN catalog.catalog_group g ON g.id = i.group_id
WHERE g.code_normalized = 'exam'
  AND i.code_normalized = 'tsa'
ON CONFLICT (exam_item_id) DO NOTHING;

UPDATE exam.exam_kind_profile p
SET structure_rules = '{ "maxBlocksPerPart": 60, "topicMatrixMaxRows": 20, "pointsPerQuestion": 1,
  "answerTypes": ["SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER", "MATCHING"],
  "unitShapes": { "SINGLE_CHOICE": { "options": [4] }, "TRUE_FALSE": { "statements": [3, 4] } },
  "childDifficultyFullCoverage": true, "rowDifficultyGateOnSave": true,
  "positionRowSubjects": ["TOAN"], "rowPercentSubjects": ["TOAN"], "mapidUnresolvedAllowed": true,
  "sections": {
    "LY":   { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 14, "PART": 14 } },
    "HOA":  { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } },
    "SINH": { "sets": [2, 3], "setSize": [3, 5], "numericAnswerMin": 1, "lockedCount": { "FULL": 13, "PART": 13 } } } }'::jsonb
FROM catalog.catalog_item i
JOIN catalog.catalog_group g ON g.id = i.group_id
WHERE p.exam_item_id = i.id
  AND g.code_normalized = 'exam'
  AND i.code_normalized = 'tsa'
  AND p.structure_rules IS NULL;
