import * as legacy from "../../src/main/resources/static/js/api.js";
import {profileFrom,sessionsFrom,deletionPreviewFrom,sessionPath,riskConfig,riskProof,uncertainStatus,type Profile,type Session,type DeletionPreview} from "./profile-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
export const clearSession=()=>legacy.clearTokens(true);
function requireAuth(){if(!legacy.isLoggedIn())throw new legacy.ApiError(401,{message:"Требуется вход."});}
export async function readProfile():Promise<Profile>{requireAuth();return profileFrom(await legacy.api("GET","/api/v1/users/me",undefined,{retry:true}));}
export async function saveName(body:{fullName:string}):Promise<Profile>{requireAuth();return profileFrom(await legacy.api("PATCH","/api/v1/users/me",body,{retry:false}));}
export async function changePassword(body:{currentPassword:string;newPassword:string}):Promise<void>{requireAuth();await legacy.api("PATCH","/api/v1/users/me",body,{retry:false});clearSession();}
export async function readSessions():Promise<Session[]>{requireAuth();return sessionsFrom(await legacy.api("GET","/api/v1/auth/sessions",undefined,{retry:true}));}
export async function revokeSession(id:string,current:boolean){requireAuth();await legacy.api("DELETE",sessionPath(id),undefined,{retry:false});if(current)clearSession();}
export async function logoutAll(){requireAuth();await legacy.api("POST","/api/v1/auth/logout-all",undefined,{retry:false});}
export async function logout(){requireAuth();await legacy.api("POST","/api/v1/auth/logout",undefined,{auth:false,retry:false});}
export async function readDeletionPreview():Promise<DeletionPreview>{requireAuth();return deletionPreviewFrom(await legacy.api("GET","/api/v1/users/me/deletion-preview",undefined,{retry:true}));}
export async function deleteAccount(body:{currentPassword:string;confirm:boolean;deleteOwnedTrips:boolean}){requireAuth();await legacy.api("POST","/api/v1/users/me/deletion",body,{retry:false});clearSession();}
export type RiskState={status:"none"|"challenge"|"blocked"|"unavailable";siteKey?:string;message?:string};
export async function readRisk():Promise<RiskState>{requireAuth();try{const cfg=riskConfig(await legacy.api("GET","/api/v1/auth/risk/config",undefined,{retry:false}));return cfg.siteKey?{status:"challenge",siteKey:cfg.siteKey}:{status:"unavailable",message:"Дополнительная проверка требуется, но CAPTCHA временно недоступна."};}catch(e){if(e instanceof legacy.ApiError&&e.status===400&&e.message.includes("Дополнительная проверка не требуется"))return {status:"none"};if(e instanceof legacy.ApiError&&e.code==="ACCOUNT_RESTRICTED")return {status:"blocked",message:"Расходные операции временно ограничены сервером."};throw e;}}
export async function verifyRisk(token:string){requireAuth();await legacy.api("POST","/api/v1/auth/risk/verify",riskProof(token),{retry:false});}
export function profileError(e:unknown){const status=e instanceof legacy.ApiError?e.status:null;const raw=e instanceof legacy.ApiError?e.message:"Не удалось выполнить запрос.";return {status,uncertain:uncertainStatus(status),message:raw+(e instanceof legacy.ApiError&&e.retryAfter?" Повтори не раньше чем через "+e.retryAfter+" с.":"")};}
