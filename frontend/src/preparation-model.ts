import {routeUuid} from "./public-routes-api.ts";
import {categories,paces,transportOptions,type Preferences} from "./traveler-profile-model.ts";
export {paces,transportOptions};
export const PREPARATIONS="/api/v1/trip-preparations";
export type Fields={city:string|null;startDate:string|null;endDate:string|null;budget:number|null;adultsCount:number|null;childrenCount:number|null;interests:string[]|null;pace:keyof typeof paces|null;transportPreference:keyof typeof transportOptions|null;maxDailyWalkingKm:number|null};
export type FormFields=Record<keyof Fields,string>;
export const blank:FormFields={city:"",startDate:"",endDate:"",budget:"",adultsCount:"",childrenCount:"",interests:"",pace:"",transportPreference:"",maxDailyWalkingKm:""};
export type Hint={kind:"NAME"|"CATEGORY";text:string;category:string;interests:string[]};
export type Preparation={id:string;version:number;state:"OPEN"|"CREATED"|"CANCELLED";fields:Fields;readyToConfirm:boolean;questions:string[];searchHints:Hint[];mode:string;createdTripId:number|null;expiresAt:string};
const invalid=()=>new Error("Сервер не подтвердил корректное состояние черновика.");
const privatePattern=/(https?:\/\/|www\.|[\w.+-]+@[\w.-]+\.[\p{L}]{2,}|(?<!\d)(?:\+7|8)[ ()-]*(?:\d[ ()-]*){9}\d(?!\d)|(?:ул\.|улица|проспект|квартира|паспорт|пароль|токен|api[_ -]?key)\s*[:№]?\s*\S)/iu;
const controls=/[\u0000-\u001f\u007f-\u009f]/u;
const messageControls=/[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f-\u009f]/u;
function obj(v:unknown){if(!v||typeof v!=="object"||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function count(v:unknown,min:number,max:number,label:string){if(typeof v!=="number"||!Number.isSafeInteger(v)||v<min||v>max)throw Error(label);return v}
function bounded(v:unknown,max:number,label:string){if(typeof v!=="string"||!v.trim()||[...v].length>max||controls.test(v)||privatePattern.test(v))throw Error(label);return v.trim()}
function optional(v:unknown,max:number,label:string){return v===null?null:bounded(v,max,label)}
function date(v:unknown){if(v===null)return null;if(typeof v!=="string"||!/^\d{4}-\d{2}-\d{2}$/.test(v)||!Number.isFinite(Date.parse(v))||new Date(v).toISOString().slice(0,10)!==v||Number(v.slice(0,4))<1900||Number(v.slice(0,4))>2100)throw Error("Укажи корректную дату (1900–2100).");return v}
function amount(v:unknown){if(v===null)return null;if(typeof v!=="number"||!Number.isFinite(v)||v<0||v>9999999999.99||!/^\d+(?:\.\d{1,2})?$/.test(String(v)))throw Error("Бюджет: от 0 до 9 999 999 999,99 ₽.");return v}
function list(v:unknown,max:number){if(!Array.isArray(v)||v.length>max)throw Error("Слишком много интересов.");return [...new Set(v.map(x=>bounded(x,50,"Интерес: до 50 символов, без личных данных.")))]}
function enumValue<T extends string>(v:unknown,values:Record<T,string>){if(v===null)return null;if(typeof v!=="string"||!Object.hasOwn(values,v))throw Error("Недопустимый вариант.");return v as T}
export function fieldsFrom(value:unknown):Fields{
 const x=obj(value),city=optional(x.city,100,"Город: до 100 букв, без адресов и контактов.");
 if(city!==null&&!/^[\p{L}\p{M} .'-]{1,100}$/u.test(city))throw Error("Укажи название города, без адреса.");
 return {city,startDate:date(x.startDate),endDate:date(x.endDate),budget:amount(x.budget),adultsCount:x.adultsCount===null?null:count(x.adultsCount,1,20,"Взрослых: 1–20."),childrenCount:x.childrenCount===null?null:count(x.childrenCount,0,19,"Детей: 0–19."),interests:x.interests===null?null:list(x.interests,20),pace:enumValue(x.pace,paces),transportPreference:enumValue(x.transportPreference,transportOptions),maxDailyWalkingKm:x.maxDailyWalkingKm===null?null:count(x.maxDailyWalkingKm,1,50,"Пешком за день: 1–50 км.")};
}
export function fromFields(f:Fields):FormFields{return {...blank,...Object.fromEntries(Object.entries(f).map(([k,v])=>[k,v===null?"":Array.isArray(v)?v.join(", "):String(v)]))} as FormFields}
export function toFields(f:FormFields):Fields{
 const str=(s:string)=>s.trim()||null;
 const num=(s:string,decimal=false)=>{const a=s.trim().replace(",",".");if(!a)return null;if(!(decimal?/^\d+(?:\.\d{1,2})?$/:/^\d+$/).test(a))throw Error("Укажи корректное число.");return Number(a)};
 return fieldsFrom({city:str(f.city),startDate:str(f.startDate),endDate:str(f.endDate),budget:num(f.budget,true),adultsCount:num(f.adultsCount),childrenCount:num(f.childrenCount),interests:f.interests.trim()?f.interests.split(",").map(s=>s.trim()).filter(Boolean):[],pace:str(f.pace),transportPreference:str(f.transportPreference),maxDailyWalkingKm:num(f.maxDailyWalkingKm)});
}
export function complete(f:Fields){return !!(f.city&&f.startDate&&f.endDate&&f.budget!==null&&f.adultsCount!==null&&f.childrenCount!==null&&f.endDate>=f.startDate&&(Date.parse(f.endDate)-Date.parse(f.startDate))/86400000<14&&f.adultsCount+f.childrenCount<=20)}
export function validateMessage(s:string){if(!s.trim())throw Error("Введи описание поездки.");if([...s].length>2000||messageControls.test(s))throw Error("Описание: не более 2000 символов.");if(privatePattern.test(s))throw Error("Не отправляй в диалог адреса, контакты, пароли и ключи.");return s.trim()}
export function preparationFrom(value:unknown,id?:string):Preparation{
 const x=obj(value);const state=x.state;if(typeof x.id!=="string"||!routeUuid.test(x.id)||id&&id!==x.id||!["OPEN","CREATED","CANCELLED"].includes(String(state))||typeof x.readyToConfirm!=="boolean"||typeof x.mode!=="string"||typeof x.expiresAt!=="string"||!Number.isFinite(Date.parse(x.expiresAt))||!Array.isArray(x.questions)||!Array.isArray(x.searchHints)||x.searchHints.length>6)throw invalid();
 const fields=fieldsFrom(x.fields);
 const questions=x.questions.map(q=>bounded(q,150,"Некорректный вопрос."));
 const hints=x.searchHints.map(v=>{const h=obj(v);if(h.kind!=="NAME"&&h.kind!=="CATEGORY")throw invalid();return {kind:h.kind,text:bounded(h.text,120,"Некорректная подсказка."),category:bounded(h.category,50,"Некорректная категория."),interests:list(h.interests,5)}});
 const createdTripId=x.createdTripId===null?null:count(x.createdTripId,1,Number.MAX_SAFE_INTEGER,"Некорректный ID поездки.");
 if((state==="CREATED")!==(createdTripId!==null)||x.readyToConfirm!==(state==="OPEN"&&questions.length===0)||x.readyToConfirm&&!complete(fields))throw invalid();
 return {id:x.id,version:count(x.version,0,Number.MAX_SAFE_INTEGER,"Некорректная версия."),state:state as Preparation["state"],fields,questions,searchHints:hints as Hint[],readyToConfirm:x.readyToConfirm,mode:x.mode,createdTripId,expiresAt:x.expiresAt};
}
export function copyDefaults(f:FormFields,p:Preferences):FormFields{
 return {...f,pace:f.pace||p.pace||"",transportPreference:f.transportPreference||p.transportPreference||"",maxDailyWalkingKm:f.maxDailyWalkingKm||(p.maxDailyWalkingKm===null?"":String(p.maxDailyWalkingKm)),interests:f.interests||p.favoriteCategories.map(c=>categories[c]).join(", ")};
}
export function tripIdFrom(value:unknown){const x=obj(value);return {tripId:count(x.tripId,1,Number.MAX_SAFE_INTEGER,"Сервер не вернул идентификатор поездки.")}}
