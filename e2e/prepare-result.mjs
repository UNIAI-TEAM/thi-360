import fs from "node:fs";
import path from "node:path";
export default class {
  rows=[]; onTestEnd(t,r){
    const att=r.attachments.filter(a=>a.name==="ordinary-prepare-start"&&a.contentType==="application/json");
    const observation=att.length===1&&att[0].body?JSON.parse(att[0].body):null;
    this.rows.push({id:t.id,title:t.title,status:r.status,retry:r.retry,observation});
  }
  onEnd(result){
    const row=this.rows[0],ok=result.status==="passed"&&this.rows.length===1&&row.id===process.env.EXAM_TEST_ID&&row.retry===0&&row.status==="passed"&&row.observation?.prepareStatus===200&&row.observation?.startStatus===202;
    fs.writeFileSync(path.join(process.env.EXAM_BOX,"methods.json"),JSON.stringify({status:ok?"passed":"failed",rows:this.rows}),{flag:"wx"});
    if(!ok)return {status:"failed"};
  }
}
