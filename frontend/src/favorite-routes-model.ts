import {validatePage,CatalogError,routeUuid,type Page} from "./public-routes-api.ts";
export const favoritePageSizes=[6,12,24] as const;
export const favoriteLoginPath="#/login?returnTo=%2Ffavorites";
export function favoritePagePath(page:number,size:number){
 if(!Number.isInteger(page)||page<0||page>1000||!Number.isInteger(size)||size<1||size>50)throw new CatalogError("invalid","Некорректная страница избранного.");
 return "/api/v1/users/me/favorite-routes?"+new URLSearchParams({page:String(page),size:String(size)});
}
export function favoriteRemovePath(id:string){if(!routeUuid.test(id))throw new CatalogError("invalid","Некорректный маршрут.");return "/api/v1/public-routes/"+id+"/favorite";}
export function validateFavoritePage(data:unknown,page:number,size:number):Page{
 const result=validatePage(data,page,size);
 if(result.content.some(card=>!card.favorite))throw new CatalogError("invalid","Сервер вернул маршрут вне избранного.");
 return result;
}
export function previousIfEmpty(data:Page):number{return data.page>0&&data.content.length===0?data.page-1:data.page;}
