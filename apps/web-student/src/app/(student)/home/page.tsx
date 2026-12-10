import type { Metadata } from "next";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { StudentWorkspaceSkeleton } from "@/components/student-workspace-shell";
import { StudentHomeView } from "@/features/home/student-home-view";

export async function generateMetadata(): Promise<Metadata> {
  const home = await getTranslations("home");
  return { title: home("pageTitle") };
}

export default function HomePage() {
  return (
    <Suspense fallback={<StudentWorkspaceSkeleton />}>
      <StudentHomeView />
    </Suspense>
  );
}
