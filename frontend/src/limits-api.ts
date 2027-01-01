import * as legacy from "../../src/main/resources/static/js/api.js";
import {limitsFrom,limitsPath,type MyLimits} from "./limits-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
export async function readLimits():Promise<MyLimits>{
 if(!legacy.isLoggedIn())throw new legacy.ApiError(401,{message:"Требуется вход."});
 return limitsFrom(await legacy.api("GET",limitsPath,undefined,{retry:true}));
}
export function limitsError(e:unknown){
 const status=e instanceof legacy.ApiError?e.status:null;
 return {status,message:status===401?"Войди снова, чтобы увидеть свои лимиты.":status===403?"Нет доступа к лимитам аккаунта.":status===429?"Слишком много запросов. "+(e instanceof legacy.ApiError&&e.retryAfter?"Повтори не раньше чем через "+e.retryAfter+" с.":"Попробуй позже."):e instanceof legacy.ApiError?e.message:e instanceof Error&&e.message.includes("данные лимитов")?e.message:"Не удалось загрузить актуальные данные. Попробуй позже."};
}
