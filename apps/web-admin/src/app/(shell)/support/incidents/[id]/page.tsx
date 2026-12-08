import {Suspense} from "react";
import {Incident} from "@/features/support/incident";
export default async function Page({params}:{params:Promise<{id:string}>}){const {id}=await params;return <Suspense><Incident id={id}/></Suspense>;}
