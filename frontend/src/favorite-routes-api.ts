import * as legacy from "../../src/main/resources/static/js/api.js";
import {favoritePagePath,favoriteRemovePath,validateFavoritePage} from "./favorite-routes-model.ts";
import {type Page} from "./public-routes-api";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
export const ApiError=legacy.ApiError;
function requireLogin(){if(!legacy.isLoggedIn())throw new ApiError(401,{message:"Войди, чтобы открыть избранное."});}
export async function listFavorites(page:number,size:number):Promise<Page>{
 requireLogin();
 return validateFavoritePage(await legacy.api("GET",favoritePagePath(page,size),undefined,{retry:true}),page,size);
}
export async function removeFavorite(id:string):Promise<void>{
 requireLogin();
 await legacy.api("DELETE",favoriteRemovePath(id),undefined,{retry:false});
}
export function favoriteError(error:unknown):{title:string;message:string;auth:boolean}{
 if(error instanceof ApiError){
  if(error.status===401)return {title:"Сессия завершена",message:"Войди снова, чтобы открыть своё избранное.",auth:true};
  if(error.status===403)return {title:"Нет доступа",message:error.message,auth:false};
  if(error.status===503&&/отключ[её]н/i.test(error.message))return {title:"Каталог пока отключён",message:"Избранное недоступно, пока отключены опубликованные маршруты.",auth:false};
  if(error.status===429)return {title:"Слишком много запросов",message:error.message+(error.retryAfter?" Повтори не раньше чем через "+error.retryAfter+" с.":""),auth:false};
 }
 return {title:"Не удалось загрузить избранное",message:error instanceof Error?error.message:"Попробуй ещё раз.",auth:false};
}
