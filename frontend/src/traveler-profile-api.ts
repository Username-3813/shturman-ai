import * as legacy from "../../src/main/resources/static/js/api.js";
import {profilePath,travelerProfileFrom,deletionPath,saveBody,refreshRequired,type TravelerProfile} from "./traveler-profile-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
function auth(){if(!legacy.isLoggedIn())throw new legacy.ApiError(401,{message:"Требуется вход."});}
export async function loadTravelerProfile():Promise<TravelerProfile>{auth();return travelerProfileFrom(await legacy.api("GET",profilePath,undefined,{retry:true}));}
export async function saveTravelerProfile(body:ReturnType<typeof saveBody>):Promise<TravelerProfile>{auth();const p=travelerProfileFrom(await legacy.api("PUT",profilePath,body,{retry:false}));if(!p.saved)throw Error("Сохранение не подтверждено.");return p;}
export async function deleteTravelerProfile(revision:string|null):Promise<void>{auth();const value=await legacy.api("DELETE",deletionPath(revision),undefined,{retry:false});if(value!==null)throw Error("Удаление не подтверждено.");}
export function requestError(e:unknown){const status=e instanceof legacy.ApiError?e.status:null;return {status,needsRefresh:refreshRequired(status),message:status===409?"Профиль изменён в другом окне. Загрузи актуальные данные, чтобы не перезаписать их.":e instanceof legacy.ApiError?e.message:"Не удалось подтвердить результат. Загрузи актуальные данные перед повтором."};}
