import {routeUuid} from "./public-routes-api.ts";
import {validPassword,emailStatus,type EmailStatus} from "./registration-model.ts";
export type Profile=EmailStatus&{fullName:string;role:"USER"|"OPS"|"ADMIN"};
export type Session={id:string;createdAt:string;lastRefreshedAt:string;expiresAt:string;absoluteExpiresAt:string;current:boolean};
export type DeletionPreview={ownedTrips:number;sharedOwnedTrips:number;otherTrips:number;exports:number};
export function profileFrom(value:unknown):Profile{
 const p=emailStatus(value),r=value as Record<string,unknown>;
 if(typeof r.fullName!=="string"||!r.fullName.trim()||r.fullName.length>255||!["USER","OPS","ADMIN"].includes(String(r.role)))throw Error("Некорректный профиль.");
 return {...p,fullName:r.fullName,role:r.role as Profile["role"]};
}
export function sessionsFrom(value:unknown):Session[]{
 if(!Array.isArray(value))throw Error("Некорректный список сессий.");
 const ids=new Set<string>();let currents=0;
 return value.map(s=>{if(!s||typeof s.id!=="string"||!routeUuid.test(s.id)||ids.has(s.id)||typeof s.current!=="boolean"||["createdAt","lastRefreshedAt","expiresAt","absoluteExpiresAt"].some(k=>typeof s[k]!=="string"||!Number.isFinite(Date.parse(s[k]))))throw Error("Некорректная сессия.");ids.add(s.id);if(s.current&&++currents>1)throw Error("Некорректная текущая сессия.");return {id:s.id,createdAt:s.createdAt,lastRefreshedAt:s.lastRefreshedAt,expiresAt:s.expiresAt,absoluteExpiresAt:s.absoluteExpiresAt,current:s.current};});
}
export function deletionPreviewFrom(value:unknown):DeletionPreview{
 if(!value||typeof value!=="object")throw Error("Некорректные данные удаления.");
 const r=value as Record<string,unknown>;for(const k of ["ownedTrips","sharedOwnedTrips","otherTrips","exports"])if(typeof r[k]!=="number"||!Number.isSafeInteger(r[k])||Number(r[k])<0)throw Error("Некорректные данные удаления.");
 if(Number(r.sharedOwnedTrips)>Number(r.ownedTrips))throw Error("Некорректные данные совместных поездок.");
 return {ownedTrips:Number(r.ownedTrips),sharedOwnedTrips:Number(r.sharedOwnedTrips),otherTrips:Number(r.otherTrips),exports:Number(r.exports)};
}
export function nameBody(fullName:string){const name=fullName.trim();if(!name||name.length>255)throw Error("Укажи имя (до 255 символов).");return {fullName:name};}
function currentPasswordValid(value:string){return !!value.trim()&&new TextEncoder().encode(value).length<=72;}
export function passwordBody(currentPassword:string,newPassword:string,repeat:string){if(!currentPasswordValid(currentPassword))throw Error("Введи текущий пароль.");if(!validPassword(newPassword))throw Error("Новый пароль от 8 символов, с буквой и цифрой, максимум 72 байта.");if(newPassword!==repeat)throw Error("Пароли не совпадают.");return {currentPassword,newPassword};}
export function deletionBody(currentPassword:string,confirm:boolean,deleteOwnedTrips:boolean){if(!currentPasswordValid(currentPassword)||!confirm||!deleteOwnedTrips)throw Error("Введи текущий пароль и оба подтверждения.");return {currentPassword,confirm:true,deleteOwnedTrips:true};}
export function sessionPath(id:string){if(!routeUuid.test(id))throw Error("Некорректная сессия.");return "/api/v1/auth/sessions/"+id;}
export function riskProof(token:string){if(!token.trim()||token.length>4096)throw Error("Пройди CAPTCHA.");return {token};}
export function riskConfig(value:unknown){if(!value||typeof value!=="object"||typeof (value as Record<string,unknown>).captchaSiteKey!=="string"||String((value as Record<string,unknown>).captchaSiteKey).length>4096)throw Error("Некорректная конфигурация CAPTCHA.");return {siteKey:String((value as Record<string,unknown>).captchaSiteKey)};}
export function uncertainStatus(status:number|null){return status===null||status===0||status>=500;}
