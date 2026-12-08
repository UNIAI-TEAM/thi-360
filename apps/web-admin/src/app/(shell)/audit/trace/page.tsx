import { Trace } from "@/features/audit/trace";
import { paramsString } from "@/features/audit/params";
export default async function Page({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  return <Trace search={paramsString(await searchParams)} />;
}
