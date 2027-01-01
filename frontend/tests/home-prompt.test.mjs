import test from "node:test";
import assert from "node:assert/strict";
import {composeHomePrompt} from "../src/home-prompt.ts";
const params={days:"5",people:"2",budget:"0"};
test("home draft preserves text, optional parameters and zero budget",()=>{
 assert.equal(composeHomePrompt("  Казань  ",true,params),"Казань. Длительность, дней: 5. Участников: 2. Бюджет, ₽: 0");
 assert.equal(composeHomePrompt("Казань",false,params),"Казань");
 assert.throws(()=>composeHomePrompt(" ",false,params));
});
test("home never silently truncates a prompt with extra parameters",()=>{
 assert.equal(composeHomePrompt("а".repeat(2000),false,params).length,2000);
 assert.throws(()=>composeHomePrompt("а".repeat(2000),true,params),/2000/);
});
