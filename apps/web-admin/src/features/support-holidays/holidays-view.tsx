"use client";

import {
  defaultSupportHolidaysApiDeps,
  type SupportHolidaysApiDeps,
} from "./api";

export interface SupportHolidaysViewProps {
  deps?: SupportHolidaysApiDeps;
  initialYear?: number;
}

export function SupportHolidaysSkeleton() {
  return <div role="status" aria-busy="true" />;
}

export function SupportHolidaysView({
  deps = defaultSupportHolidaysApiDeps,
  initialYear,
}: SupportHolidaysViewProps) {
  void deps;
  void initialYear;
  return <div />;
}
