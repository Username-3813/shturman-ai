import * as legacy from "../../src/main/resources/static/js/api.js";
import {PreparationSession,QUESTIONS,MODES} from "../../src/main/resources/static/js/views/preparation-session.js";
import {preparationFrom,tripIdFrom,PREPARATIONS,type Preparation,type Fields} from "./preparation-model.ts";
export type Pending={operation:"turns"|"confirm";version:number;body?:{message?:string;expectedVersion?:number;confirmed?:boolean}|null;key:string};
export type PrepSession={view:Preparation|null;pending:Pending|null;busy:boolean;canConfirm:boolean;open(id?:string):Promise<Preparation>;refresh():Promise<Preparation|undefined>;turn(fields:Fields|null,message:string|null,ack:boolean,clear?:boolean):Promise<Preparation|undefined>;confirm():Promise<{tripId:number}|undefined>;retry():Promise<unknown>;cancel():Promise<Preparation|undefined>;abandon():void};
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
export const questions=QUESTIONS as Record<string,string>;
export const modes=MODES as Record<string,string>;
export const ApiError=legacy.ApiError;
const auth=()=>{if(!legacy.isLoggedIn())throw new legacy.ApiError(401,{message:"Требуется вход."});};
export function createPreparation():PrepSession{
 let storage:Storage|undefined;try{storage=sessionStorage}catch{}
 const session=new PreparationSession({
  get:async(path:string)=>{auth();return preparationFrom(await legacy.api("GET",path,undefined,{retry:true}),path.split("/").pop())},
  post:async(path:string,body:unknown,options:object)=>{auth();const result=await legacy.api("POST",path,body,{...options,retry:false});return path.endsWith("/confirm")?tripIdFrom(result):preparationFrom(result,path===PREPARATIONS?undefined:path.split("/").at(-2))},
  del:async(path:string,options:object)=>{auth();return preparationFrom(await legacy.api("DELETE",path,undefined,{...options,retry:false}),path.split("/").pop()?.split("?")[0])},
  key:()=>{if(!globalThis.crypto?.randomUUID)throw Error("Браузер не поддерживает безопасный повтор запроса.");return globalThis.crypto.randomUUID()},storage
 });
 return session as unknown as PrepSession;
}
export function prepError(e:unknown){const status=e instanceof legacy.ApiError?e.status:null;const details=e instanceof legacy.ApiError&&Array.isArray(e.details)?e.details.map((d:{message?:string})=>d.message).filter(Boolean).join("; "):"";return {status,message:[e instanceof Error?e.message:"Не удалось выполнить запрос.",details,e instanceof legacy.ApiError&&e.retryAfter?"Повтори не раньше чем через "+e.retryAfter+" с.":""].filter(Boolean).join(" ")}}
