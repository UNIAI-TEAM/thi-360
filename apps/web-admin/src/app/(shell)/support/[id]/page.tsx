import {Suspense} from "react";
import {Detail} from "@/features/support/detail";
export default async function Page({params}:{params:Promise<{id:string}>}){const {id}=await params;return <Suspense><Detail id={id}/></Suspense>;}
