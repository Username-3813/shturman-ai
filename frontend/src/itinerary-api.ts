import * as legacy from "../../src/main/resources/static/js/api.js";
import {GenerationSession} from "../../src/main/resources/static/js/views/generation-session.js";
import {itineraryFrom,jobFrom,type Itinerary,type Job} from "./itinerary-model.ts";
import {tripPath,tripId} from "./trips-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
function auth(){if(!legacy.isLoggedIn())throw new legacy.ApiError(401,{message:"Требуется вход."})}
export async function readItinerary(id:number):Promise<Itinerary>{auth();return itineraryFrom(await legacy.api("GET",tripPath(id)+"/itinerary",undefined,{retry:true}),id)}
export type Generation={latest:Job|null;active:boolean;checked:boolean;busy:boolean;pending:{operation:string;body:unknown;key:string;createdAt:number}|null;canStart:boolean;canRetry:boolean;sync():Promise<Job|null>;checkJob(id:number):Promise<Job>;start(operation:string,body:unknown):Promise<Job|undefined>;retry():Promise<Job|undefined>;abandon():void};
export function generation(id:number):Generation{
 const valid=tripId(id);let storage:Storage|undefined;try{storage=sessionStorage}catch{}
 return new GenerationSession({tripId:valid,
 get:async(path:string)=>{auth();const x=await legacy.api("GET",path,undefined,{retry:true});return x===null?null:jobFrom(x,valid)},
 post:async(path:string,body:unknown,options:object)=>{auth();return jobFrom(await legacy.api("POST",path,body,{...options,retry:false}),valid)},
 key:()=>{if(!globalThis.crypto?.randomUUID)throw Error("Браузер не поддерживает безопасный повтор запроса.");return globalThis.crypto.randomUUID()},storage}) as unknown as Generation;
}
export async function mapConfig(){const data=await legacy.api("GET","/api/v1/config",undefined,{auth:false,retry:false});return typeof data?.mapApiKey==="string"&&data.mapApiKey.trim()?data.mapApiKey:null}
export function routeError(e:unknown){const status=e instanceof legacy.ApiError?e.status:null;return {status,message:e instanceof legacy.ApiError?e.message+(e.retryAfter?" · ожидание "+e.retryAfter+" сек.":""):e instanceof Error?e.message:"Не удалось выполнить запрос."}}
