DELETE FROM ai.media_text
WHERE kind = 'IMAGE_DESCRIPTION';

DELETE FROM ai.output_view
WHERE output_id IN (
    SELECT id FROM ai.output WHERE feature = 'EXPLANATION'
);

DELETE FROM support.question_conflict_report
WHERE output_id IN (
    SELECT id FROM ai.output WHERE feature = 'EXPLANATION'
);

UPDATE support.ticket
SET source_id = NULL
WHERE category = 'AI'
  AND source_id IN (
      SELECT id FROM ai.output WHERE feature = 'EXPLANATION'
  );

DELETE FROM ai.output
WHERE feature = 'EXPLANATION';
