"use client";

import { FormField, Input, Select } from "@thi360/ui";
import { useState, type ComponentProps } from "react";
import { FILTER_SEARCH, FILTER_SELECT } from "@/features/users/components/list-filters";

/** Non-empty fields of a GET filter form, for a client-side navigation instead of a full page load. */
export function formQuery(form: HTMLFormElement): URLSearchParams {
  const query = new URLSearchParams();
  for (const [key, value] of new FormData(form)) {
    if (typeof value === "string" && value.trim()) query.append(key, value.trim());
  }
  return query;
}

export function FilterInput({label, search, ...props}: ComponentProps<typeof Input> & {label:string; search?:boolean}) {
  return <FormField label={label} className={search ? FILTER_SEARCH : FILTER_SELECT+" @3xl:min-w-36"}>
    {field => <Input {...props} {...field} />}
  </FormField>;
}

type ChoiceOption = { value: string; label: string; textValue?: string };
type ChoiceProps = {
  label: string;
  options: ChoiceOption[];
  value: string;
  onChange: (value: string) => void;
  searchable?: boolean | "auto";
  disabled?: boolean;
  placeholder?: string;
};
export function FilterSelect({
  label,
  options,
  value,
  onChange,
  searchable,
  disabled,
  placeholder,
}: ChoiceProps) {
  // Radix reserves the empty value for a placeholder; the API uses it for "All".
  const all = "__all__";
  return (
    <FormField label={label} className={FILTER_SELECT + " @3xl:min-w-40"}>
      {(field) => (
        <Select
          {...field}
          value={value || all}
          searchable={searchable}
          disabled={disabled}
          placeholder={placeholder}
          options={options.map((o) => ({ ...o, value: o.value || all }))}
          onValueChange={(v) => onChange(v === all ? "" : v)}
        />
      )}
    </FormField>
  );
}

export function QuerySelect({
  name,
  initial,
  label,
  options,
  searchable,
  disabled,
}: { name: string; initial: string } & Pick<
  ChoiceProps,
  "label" | "options" | "searchable" | "disabled"
>) {
  const [value, setValue] = useState(initial);
  return (
    <>
      <FilterSelect
        label={label}
        options={options}
        value={value}
        onChange={setValue}
        searchable={searchable}
        disabled={disabled}
      />
      {value && <input name={name} value={value} type="hidden" />}
    </>
  );
}
