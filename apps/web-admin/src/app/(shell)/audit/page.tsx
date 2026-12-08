import { Search } from "@/features/audit/search";
import { paramsString } from "@/features/audit/params";
type Props = {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
};
export default async function Page({ searchParams }: Props) {
  return <Search search={paramsString(await searchParams)} />;
}
