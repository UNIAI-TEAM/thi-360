-- UNI-3111 (BA 1797): QUESTION_SET child types are restricted to SINGLE_CHOICE, SHORT_ANSWER,
-- TRUE_FALSE. Update the unpublishable THPTQG_LITERATURE_2025 template and any matching demo
-- exam structures so the Reading block uses standalone ESSAY questions (5 x 0.8 pts) instead of
-- QUESTION_SET with childAnswerType ESSAY.

UPDATE exam.exam_template
SET expert_note = 'Đọc hiểu gồm 5 câu tự luận, tổng 4 điểm; điểm từng câu theo hướng dẫn chấm.',
    structure = jsonb_set(
        structure,
        '{parts,0,sections,0,blocks,0}',
        (structure #> '{parts,0,sections,0,blocks,0}')
            || '{"questionType":"ESSAY","setCount":null,"setSize":null,"childAnswerType":null}'::jsonb
    )
WHERE code = 'THPTQG_LITERATURE_2025'
  AND structure #>> '{parts,0,sections,0,blocks,0,templateGroupCode}' = 'THPTQG_VAN_READING'
  AND structure #>> '{parts,0,sections,0,blocks,0,childAnswerType}' = 'ESSAY';

UPDATE exam.exam_structure
SET parts = jsonb_set(
        parts,
        '{parts,0,sections,0,blocks,0}',
        (parts #> '{parts,0,sections,0,blocks,0}')
            || '{"questionType":"ESSAY","setCount":null,"setSize":null,"childAnswerType":null}'::jsonb
    ),
    updated_at = now()
WHERE parts #>> '{parts,0,sections,0,blocks,0,templateGroupCode}' = 'THPTQG_VAN_READING'
  AND parts #>> '{parts,0,sections,0,blocks,0,childAnswerType}' = 'ESSAY';

UPDATE exam.exam_block_ref
SET question_type = 'ESSAY',
    answer_types = ARRAY['ESSAY']::text[]
WHERE block_id = 'be12d880-9344-553f-a18c-3f9e964eb4c3'
  AND question_type = 'QUESTION_SET'
  AND answer_types = ARRAY['QUESTION_SET', 'ESSAY']::text[];
