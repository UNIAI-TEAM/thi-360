import {spawn} from "node:child_process";
import {createServer,connect,type AddressInfo} from "node:net";
import {resolve} from "node:path";
import type {BrowserContext} from "@playwright/test";

export async function checkSpokenReturn(context:BrowserContext,origin:URL,query:string,eventId:string){
  if(origin.protocol!=="http:"||origin.hostname!=="localhost"||!origin.port||!process.env.JOURNAL_OWNER_PID)
    throw Error("Use the local JOURNAL fixture");
  const relay=createServer(down=>{
    const up=connect(Number(origin.port),origin.hostname);
    down.on("error",()=>up.destroy()); up.on("error",()=>down.destroy());
    down.on("close",()=>up.destroy());up.on("close",()=>down.destroy());
    down.pipe(up).pipe(down);
  });
  await new Promise<void>((yes,no)=>relay.once("error",no).listen(0,"127.0.0.1",yes));
  try{
    const port=(relay.address() as AddressInfo).port;
    const child=spawn("docker",["run","--rm","--pull","never","-i","--shm-size=256m",
      "-e","JOURNAL_PORT="+origin.port,"-e","READER_FORWARD="+origin.port+":"+port,
      "--mount","type=bind,source="+resolve("tests/helpers/journal-reader")+",target=/runner,readonly",
      // Built from e2e/accessibility/orca with BROWSER=firefox; see its README.
      "--entrypoint","dbus-run-session",
      "thi360-local/uni3017-reader:gecko-2","--","timeout","80","bash","/opt/reader/boot.sh"],
      {windowsHide:true,stdio:["pipe","pipe","pipe"]});
    let output="",status="";
    child.stdout.on("data",b=>output+=b);
    child.stderr.on("data",b=>status=(status+b).slice(-4096));
    const done=new Promise<void>((yes,no)=>{child.on("error",no);child.on("close",code=>{
      if(code===0 && output.split(/\r?\n/).includes("JOURNAL_READER focus-announced detail-opened return-announced card-width=500"))yes();
      else no(Error("Orca check failed ("+code+"): "+status.split("\n").filter(l=>/Error|Exception|denied|not found|No such|readonly|unbound|failed/i.test(l)).map(l=>l.replace(/[\w.-]{40,}/g,"[redacted]").slice(0,180)).slice(-4).join("; ")));
    });});
    const cookies=await context.cookies(origin.origin);
    child.stdin.end(JSON.stringify({cookies,query,eventId,detail:"Event details"}));
    await done;
  }finally{relay.close();}
}
