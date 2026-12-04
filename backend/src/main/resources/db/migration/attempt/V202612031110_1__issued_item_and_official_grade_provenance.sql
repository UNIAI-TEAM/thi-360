ALTER TABLE attempt.attempt_item ADD COLUMN issued_mapid_ids uuid[],
    ADD CONSTRAINT ck_issued_mapid_ids CHECK (array_position(issued_mapid_ids, NULL) IS NULL);

CREATE TRIGGER keep_issued_mapids BEFORE UPDATE OF issued_mapid_ids ON attempt.attempt_item
    FOR EACH ROW WHEN (OLD.issued_mapid_ids IS DISTINCT FROM NEW.issued_mapid_ids)
    EXECUTE FUNCTION attempt.retain_score_history();

CREATE TABLE attempt.official_grade_revision (
    id uuid PRIMARY KEY,
    attempt_id uuid NOT NULL,
    revision_no bigint NOT NULL CHECK (revision_no > 0),
    previous_id uuid,
    attempt_version bigint NOT NULL,
    initial_issuance boolean NOT NULL,
    source_kind text NOT NULL CHECK (source_kind IN ('AUTOMATIC','ESSAY_FINAL','CORRECTION')),
    correction_publication_id uuid UNIQUE REFERENCES attempt.score_publication(id),
    effective_at timestamptz NOT NULL,
    exam_id uuid NOT NULL,
    exam_version_no integer NOT NULL,
    exam_kind_code text NOT NULL,
    scope text NOT NULL,
    part_code text,
    subject_id uuid,
    grant_id uuid NOT NULL,
    scoring_method text NOT NULL,
    raw_score numeric NOT NULL,
    display_score numeric NOT NULL,
    raw_max numeric NOT NULL,
    scale_max numeric,
    end_reason text,
    fault_flag text,
    UNIQUE (attempt_id, revision_no),
    UNIQUE (attempt_id, attempt_version),
    UNIQUE (attempt_id, id),
    FOREIGN KEY (attempt_id, previous_id) REFERENCES attempt.official_grade_revision(attempt_id, id),
    CHECK ((previous_id IS NULL) = (revision_no = 1)),
    CHECK (NOT initial_issuance OR revision_no = 1),
    CHECK ((source_kind = 'CORRECTION') = (correction_publication_id IS NOT NULL))
);
CREATE INDEX ix_official_grade_asof ON attempt.official_grade_revision(attempt_id, effective_at DESC, revision_no DESC);

CREATE TABLE attempt.official_grade_item (
    revision_id uuid NOT NULL REFERENCES attempt.official_grade_revision(id),
    item_id uuid NOT NULL,
    question_id uuid NOT NULL,
    question_version_no integer NOT NULL,
    part_id uuid NOT NULL,
    part_code text NOT NULL,
    section_id text NOT NULL,
    block_id text NOT NULL,
    subject_id uuid,
    outcome text CHECK (outcome IN ('CORRECT','PARTIAL','WRONG','BLANK')),
    earned_points numeric,
    points_max numeric NOT NULL,
    issued_mapid_ids uuid[],
    PRIMARY KEY (revision_id, item_id)
);

CREATE TRIGGER keep_official_grade BEFORE UPDATE OR DELETE ON attempt.official_grade_revision
    FOR EACH ROW EXECUTE FUNCTION attempt.retain_score_history();
CREATE TRIGGER keep_official_grade_item BEFORE UPDATE OR DELETE ON attempt.official_grade_item
    FOR EACH ROW EXECUTE FUNCTION attempt.retain_score_history();

CREATE FUNCTION attempt.capture_official_grade(
    target uuid, new_id uuid, source_kind_arg text, initial_arg boolean, correction uuid
) RETURNS uuid LANGUAGE plpgsql AS $$
DECLARE
    current_grade attempt.attempt%ROWTYPE;
    previous_grade attempt.official_grade_revision%ROWTYPE;
BEGIN
    SELECT * INTO STRICT current_grade FROM attempt.attempt WHERE id = target FOR UPDATE;
    IF current_grade.state <> 'SCORED' OR current_grade.regrading OR current_grade.graded_at IS NULL THEN
        RAISE EXCEPTION 'An unfinished result cannot be published' USING ERRCODE = '23514';
    END IF;
    SELECT * INTO previous_grade FROM attempt.official_grade_revision
        WHERE attempt_id = target ORDER BY revision_no DESC LIMIT 1;
    IF previous_grade.attempt_version = current_grade.version THEN
        IF previous_grade.source_kind <> source_kind_arg
           OR previous_grade.correction_publication_id IS DISTINCT FROM correction THEN
            RAISE EXCEPTION 'Result revision does not match the source' USING ERRCODE = '23514';
        END IF;
        RETURN previous_grade.id;
    END IF;
    IF previous_grade.effective_at > current_grade.graded_at THEN
        RAISE EXCEPTION 'Official result precedes its previous revision' USING ERRCODE = '23514';
    END IF;
    INSERT INTO attempt.official_grade_revision
        (id, attempt_id, revision_no, previous_id, attempt_version, initial_issuance, source_kind,
         correction_publication_id, effective_at, exam_id, exam_version_no, exam_kind_code, scope, part_code,
         subject_id, grant_id, scoring_method, raw_score, display_score, raw_max, scale_max, end_reason, fault_flag)
    VALUES (new_id, target, COALESCE(previous_grade.revision_no,0) + 1, previous_grade.id, current_grade.version,
            previous_grade.id IS NULL AND initial_arg, source_kind_arg, correction, current_grade.graded_at,
            current_grade.exam_id, current_grade.exam_version_no, current_grade.exam_kind_code,
            current_grade.scope, current_grade.part_code, current_grade.subject_item_id, current_grade.grant_id,
            current_grade.result->>'practiceScoring', current_grade.raw_score, current_grade.display_score,
            current_grade.max_score, (current_grade.result->>'scaleMax')::numeric, current_grade.end_reason, current_grade.fault_flag);
    INSERT INTO attempt.official_grade_item
        (revision_id, item_id, question_id, question_version_no, part_id, part_code, section_id, block_id,
         subject_id, outcome, earned_points, points_max, issued_mapid_ids)
    SELECT new_id, i.id, i.question_id, i.question_version_no, p.id, p.part_code, i.section_id, i.block_id,
           i.subject_item_id, i.outcome, i.earned_points, i.points_max, i.issued_mapid_ids
    FROM attempt.attempt_item i
    JOIN attempt.attempt_part p ON p.id = i.part_id AND p.attempt_id = target
    WHERE i.attempt_id = target AND i.in_scope AND i.question_type <> 'QUESTION_SET'
      AND (i.parent_item_id IS NULL OR EXISTS (SELECT 1 FROM attempt.attempt_item root
               WHERE root.id = i.parent_item_id AND root.attempt_id = target AND root.in_scope));
    RETURN new_id;
END;
$$;

REVOKE ALL ON FUNCTION attempt.capture_official_grade(uuid, uuid, text, boolean, uuid) FROM PUBLIC;
DO $grant$
DECLARE
    app_role text := COALESCE(NULLIF(btrim('${auditAppRole}'), ''), current_user);
BEGIN
    EXECUTE format('GRANT USAGE ON SCHEMA attempt TO %I', app_role);
    EXECUTE format('GRANT SELECT, INSERT ON attempt.official_grade_revision, attempt.official_grade_item TO %I', app_role);
    EXECUTE format('GRANT EXECUTE ON FUNCTION attempt.capture_official_grade(uuid, uuid, text, boolean, uuid) TO %I', app_role);
END;
$grant$;
