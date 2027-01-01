import * as legacy from "../../src/main/resources/static/js/api.js";
import {CatalogError,type Card} from "./public-routes-api";
import {publicRoutePath,validateDetail,validateCard,validateCopyResult,validateReport,type CopyBody,type Detail,type Report,type CopyResult} from "./public-route-detail-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
export const isLoggedIn=legacy.isLoggedIn as ()=>boolean;
export const ApiError=legacy.ApiError;
export async function readDetail(id:string,logged:boolean,signal?:AbortSignal):Promise<Detail>{const path=publicRoutePath(id);
 if(logged){return validateDetail(await legacy.api("GET",path,undefined,{retry:false}),id);}
 let response:Response;try{response=await fetch(path,{method:"GET",credentials:"omit",cache:"no-store",redirect:"error",signal,headers:{Accept:"application/json"}})}catch(e){if(signal?.aborted)throw e;throw new CatalogError("request","Не удалось подключиться к каталогу.");}
 let data:any=null;try{data=await response.json()}catch{}
 if(!response.ok){if(response.status===404)throw new CatalogError("request","Маршрут недоступен или снят с публикации.");if(response.status===503&&typeof data?.message==="string"&&/отключ[её]н/i.test(data.message))throw new CatalogError("disabled","Публичный каталог пока отключён.");if(response.status===429)throw new CatalogError("rate","Слишком много запросов. Повтори позже.");throw new CatalogError("request","Не удалось загрузить маршрут.");}
 return validateDetail(data,id);
}
function requireAuth(){if(!isLoggedIn())throw new CatalogError("request","Войди, чтобы выполнить действие.");}
export async function favorite(id:string,selected:boolean):Promise<void>{requireAuth();await legacy.api(selected?"PUT":"DELETE",publicRoutePath(id)+"/favorite",undefined,{retry:false});}
export async function rate(id:string,score:number):Promise<Card>{requireAuth();if(!Number.isInteger(score)||score<1||score>5)throw Error("Оценка от 1 до 5.");return validateCard(await legacy.api("PUT",publicRoutePath(id)+"/rating",{score},{retry:false}),id);}
export async function myReport(id:string):Promise<Report|null>{requireAuth();try{return validateReport(await legacy.api("GET",publicRoutePath(id)+"/my-report",undefined,{retry:false}),id);}catch(e){if(e instanceof ApiError&&e.status===404)return null;throw e;}}
export async function report(id:string,body:{reason:string;details:string|null}):Promise<Report>{requireAuth();return validateReport(await legacy.api("POST",publicRoutePath(id)+"/reports",body,{retry:false}),id);}
export async function copyRoute(id:string,body:CopyBody,key:string):Promise<CopyResult>{requireAuth();return validateCopyResult(await legacy.api("POST",publicRoutePath(id)+"/copy",body,{retry:false,headers:{"Idempotency-Key":key}}));}
export function detailError(error:unknown){if(error instanceof ApiError){return error.message+(error.retryAfter?" Повтори не раньше чем через "+error.retryAfter+" с.":"");}return error instanceof Error?error.message:"Не удалось выполнить действие.";}
export function uncertainCopy(error:unknown){return !(error instanceof ApiError)||error.status===0||error.status>=500||error.status===409&&["IDEMPOTENCY_CONFLICT","IDEMPOTENCY_IN_PROGRESS"].includes(error.code||"");}
