import * as legacy from "../../src/main/resources/static/js/api.js";
import {tripPath,tripFrom,listPath,pageFrom,actionsFor,actionBody,sameTrip,mutationNeedsRefresh,type Trip,type TripPage,type TripSort,type TripAction} from "./trips-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
function auth(){if(!legacy.isLoggedIn())throw new legacy.ApiError(401,{message:"Требуется вход."})}
export async function loadTrips(page:number,size:number,sort:TripSort):Promise<TripPage>{auth();return pageFrom(await legacy.api("GET",listPath(page,size,sort),undefined,{retry:true}),page,size)}
export async function loadTrip(id:unknown):Promise<Trip>{auth();return tripFrom(await legacy.api("GET",tripPath(id),undefined,{retry:true}))}
export async function changeTrip(snapshot:Trip,action:TripAction,title?:string):Promise<void>{
 auth();if(!actionsFor(snapshot).includes(action))throw Error("Действие недоступно.");
 // The separate archive/delete endpoints do not accept a version. Verify latest state first;
 // the server still owns access and transition checks. Never retry a mutation automatically.
 const latest=await loadTrip(snapshot.id);if(!sameTrip(snapshot,latest))throw new legacy.ApiError(409,{message:"Поездка изменилась. Обнови данные."});
 const path=tripPath(snapshot.id);
 if(action==="delete"){const result=await legacy.api("DELETE",path,undefined,{retry:false});if(result!==null)throw Error("Удаление не подтверждено.");return}
 if(action==="ARCHIVED"){const result=tripFrom(await legacy.api("POST",path+"/archive",undefined,{retry:false}),true);if(result.id!==snapshot.id||result.status!=="ARCHIVED")throw Error("Архивация не подтверждена.");return}
 const body=actionBody(snapshot,action,title);const result=tripFrom(await legacy.api("PATCH",path,body,{retry:false}));
 if(result.id!==snapshot.id||result.myRole!=="OWNER"||(action==="rename"?result.title!==body.title:result.status!==action))throw Error("Изменение не подтверждено.");
}
export function tripError(e:unknown){const status=e instanceof legacy.ApiError?e.status:null;
 return {status,needsRefresh:mutationNeedsRefresh(status),message:status===404?"Поездка не найдена или больше недоступна.":status===409?"Поездка изменилась. Обнови актуальные данные.":status===429?"Слишком много запросов. "+(e instanceof legacy.ApiError&&e.retryAfter?"Повтори не раньше чем через "+e.retryAfter+" с.":"Попробуй позже."):e instanceof legacy.ApiError?e.message:e instanceof Error?e.message:"Не удалось выполнить запрос."}}
