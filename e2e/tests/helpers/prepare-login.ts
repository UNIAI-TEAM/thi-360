import type {Browser} from "@playwright/test";
import { WEB_URL } from "./editor-qa";

export async function login(browser: Browser, role: "BUYER"|"READER"|"MAKER"|"REVIEWER"|"LEARNER"|"OPERATOR"){
  if(new URL(WEB_URL).hostname!=="localhost") throw new Error("Private realm only");
  const password=process.env.EXAM_FIXTURE_PASSWORD, identifier=process.env["EXAM_LOGIN_"+role];
  if(!password || !identifier) throw new Error("Missing disposable account");
  const ctx=await browser.newContext();
  try{
    const reply=await ctx.request.post(WEB_URL+"/api/v1/auth/login",{headers:{origin:WEB_URL},data:{identifier,password},maxRedirects:0});
    if(reply.status()!==200) throw new Error("Fixture login refused: "+role+" (HTTP "+reply.status()+")");
    return ctx;
  }catch(error){await ctx.close(); throw error;}
}
