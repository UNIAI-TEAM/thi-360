import { Detail } from "@/features/audit/detail";
import { paramsString } from "@/features/audit/params";
export default async function Page({
  params,
  searchParams,
}: {
  params: Promise<{ id: string }>;
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  return (
    <Detail id={(await params).id} search={paramsString(await searchParams)} />
  );
}
