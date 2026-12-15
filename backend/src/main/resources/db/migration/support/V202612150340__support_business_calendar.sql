CREATE TABLE support.business_calendar_year (
    id uuid PRIMARY KEY,
    year integer NOT NULL UNIQUE CHECK (year BETWEEN 1970 AND 2100),
    source varchar(200) NOT NULL CHECK (char_length(btrim(source)) BETWEEN 1 AND 200),
    version integer NOT NULL DEFAULT 1 CHECK (version >= 1),
    updated_at timestamptz NOT NULL DEFAULT now(),
    updated_by uuid,
    updated_by_realm text CHECK (updated_by_realm IS NULL OR updated_by_realm IN ('APP', 'MASTER')),
    updated_by_name text
);

CREATE TABLE support.business_calendar_holiday (
    id uuid PRIMARY KEY,
    calendar_year integer NOT NULL REFERENCES support.business_calendar_year(year) ON DELETE CASCADE,
    holiday_date date NOT NULL,
    CONSTRAINT uq_business_calendar_holiday UNIQUE (calendar_year, holiday_date),
    CONSTRAINT ck_business_calendar_holiday_year CHECK (EXTRACT(YEAR FROM holiday_date)::integer = calendar_year)
);

CREATE INDEX idx_business_calendar_holiday_year_date
    ON support.business_calendar_holiday (calendar_year, holiday_date);
