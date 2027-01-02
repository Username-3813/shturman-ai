export const tripStatuses={DRAFT:"Черновик",PLANNING:"Планируется",READY:"Готова",ACTIVE:"В путешествии",COMPLETED:"Завершена",CANCELED:"Отменена",ARCHIVED:"В архиве"} as const;
export type TripStatus=keyof typeof tripStatuses;
export type TripRole="OWNER"|"PARTICIPANT";
export type Trip={id:number;title:string;city:string;cityTimezone:string;startDate:string;endDate:string;budget:number;currency:string;peopleCount:number;adultsCount:number;childrenCount:number;pace:string;paceSettings?:string|null;transportPreference:string|null;budgetState:string|null;interests:string[];status:TripStatus;myRole:TripRole|null;createdAt:string;updatedAt:string;version:number;arrivalTime:string|null;departureTime:string|null;maxDailyWalkingKm:number;restDays:string[]};
export type TripPage={content:Trip[];page:number;size:number;totalElements:number;totalPages:number};
export const sorts={"createdAt,desc":"Сначала новые","createdAt,asc":"Сначала старые","startDate,asc":"По дате поездки ↑","startDate,desc":"По дате поездки ↓","title,asc":"По названию А–Я","title,desc":"По названию Я–А"} as const;
export type TripSort=keyof typeof sorts;
export const tabs={all:"Все",current:"Текущие",finished:"Завершённые и отменённые",archived:"Архив"} as const;
export type TripTab=keyof typeof tabs;
export const tripActions={rename:"Переименовать",ACTIVE:"Начать поездку",COMPLETED:"Завершить поездку",CANCELED:"Отменить поездку",ARCHIVED:"В архив",delete:"Удалить навсегда"} as const;
export type TripAction=keyof typeof tripActions;
const transitions:Record<TripStatus,TripAction[]>={DRAFT:["CANCELED"],PLANNING:["CANCELED"],READY:["ACTIVE","CANCELED"],ACTIVE:["COMPLETED","CANCELED"],COMPLETED:["ARCHIVED","CANCELED"],CANCELED:["ARCHIVED"],ARCHIVED:[]};
const invalid=()=>new Error("Сервер вернул неполные или некорректные данные поездок.");
function obj(v:unknown){if(!v||typeof v!=="object"||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function count(v:unknown){if(typeof v!=="number"||!Number.isSafeInteger(v)||v<0)throw invalid();return v}
function str(v:unknown){if(typeof v!=="string"||!v.trim())throw invalid();return v}
function nullable(v:unknown){return v===null?null:str(v)}
function date(v:unknown){const s=str(v);if(!/^\d{4}-\d{2}-\d{2}$/.test(s)||!Number.isFinite(Date.parse(s))||new Date(s).toISOString().slice(0,10)!==s)throw invalid();return s}
function stamp(v:unknown){const s=str(v);if(!Number.isFinite(Date.parse(s)))throw invalid();return s}
function stringList(v:unknown){if(!Array.isArray(v))throw invalid();return v.map(str)}
export function tripId(v:unknown):number{if(typeof v==="string"&&/^[1-9]\d{0,18}$/.test(v))v=Number(v);const n=count(v);if(n<1)throw invalid();return n}
export function tripPath(id:unknown){return "/api/v1/trips/"+tripId(id)}
export function tripFrom(v:unknown,allowNullRole=false):Trip{
 const x=obj(v),status=str(x.status);if(!Object.hasOwn(tripStatuses,status))throw invalid();
 const role=x.myRole;if(role!=="OWNER"&&role!=="PARTICIPANT"&&!(allowNullRole&&role===null))throw invalid();
 const startDate=date(x.startDate),endDate=date(x.endDate);if(endDate<startDate)throw invalid();
 const budget=x.budget;if(typeof budget!=="number"||!Number.isFinite(budget)||budget<0)throw invalid();
 const peopleCount=count(x.peopleCount),adultsCount=count(x.adultsCount),childrenCount=count(x.childrenCount);if(!peopleCount||!adultsCount||peopleCount!==adultsCount+childrenCount)throw invalid();
 if(!Array.isArray(x.restDays))throw invalid();
 const interests=stringList(x.interests);
 return {id:tripId(x.id),title:str(x.title),city:str(x.city),cityTimezone:str(x.cityTimezone),startDate,endDate,budget,currency:str(x.currency),peopleCount,adultsCount,childrenCount,pace:str(x.pace),paceSettings:x.paceSettings===undefined?null:nullable(x.paceSettings),transportPreference:nullable(x.transportPreference),budgetState:nullable(x.budgetState),interests,status:status as TripStatus,myRole:role as TripRole|null,createdAt:stamp(x.createdAt),updatedAt:stamp(x.updatedAt),version:count(x.version),arrivalTime:nullable(x.arrivalTime),departureTime:nullable(x.departureTime),maxDailyWalkingKm:count(x.maxDailyWalkingKm),restDays:x.restDays.map(date)};
}
export function listPath(page:number,size:number,sort:TripSort){
 count(page);if(!Number.isSafeInteger(size)||size<1||size>100||!Object.hasOwn(sorts,sort))throw Error("Некорректная страница поездок.");
 return "/api/v1/trips?"+new URLSearchParams({page:String(page),size:String(size),sort}).toString();
}
export function pageFrom(v:unknown,page:number,size:number):TripPage{
 const x=obj(v);if(!Array.isArray(x.content))throw invalid();
 const content=x.content.map(t=>tripFrom(t));const totalElements=count(x.totalElements),totalPages=count(x.totalPages);
 if(x.page!==page||x.size!==size||content.length>size||totalPages!==Math.ceil(totalElements/size)||new Set(content.map(t=>t.id)).size!==content.length||content.length!==Math.min(size,Math.max(0,totalElements-page*size)))throw invalid();
 return {content,page,size,totalElements,totalPages};
}
export function appendPage(prev:TripPage,next:TripPage):TripPage{
 if(next.page!==prev.page+1||next.size!==prev.size||next.totalElements!==prev.totalElements||next.totalPages!==prev.totalPages||next.content.some(t=>prev.content.some(p=>p.id===t.id)))throw Error("Список поездок изменился. Обнови его перед продолжением.");
 return {...next,content:[...prev.content,...next.content]};
}
export function inTab(t:Trip,tab:TripTab){return tab==="all"||tab==="archived"&&t.status==="ARCHIVED"||tab==="finished"&&(t.status==="COMPLETED"||t.status==="CANCELED")||tab==="current"&&["DRAFT","PLANNING","READY","ACTIVE"].includes(t.status)}
export function actionsFor(t:Trip):TripAction[]{return t.myRole==="OWNER"?[...(t.status==="ARCHIVED"?[]:["rename" as const]),...transitions[t.status],"delete"]:[]}
export function actionBody(t:Trip,action:TripAction,title?:string){
 if(!actionsFor(t).includes(action)||action==="delete"||action==="ARCHIVED")throw Error("Действие недоступно.");
 if(action==="rename"){const clean=title?.trim()??"";if(!clean||clean.length>255)throw Error("Название должно содержать от 1 до 255 символов.");return {version:t.version,title:clean}}
 return {version:t.version,status:action};
}
export function sameTrip(a:Trip,b:Trip){return a.id===b.id&&a.version===b.version&&a.status===b.status&&a.myRole===b.myRole}
export function tripDays(t:Trip){return Math.round((Date.parse(t.endDate)-Date.parse(t.startDate))/86400000)+1}
export function dateLabel(s:string){return new Intl.DateTimeFormat("ru-RU",{day:"numeric",month:"short",year:"numeric",timeZone:"UTC"}).format(new Date(s+"T00:00:00Z"))}
export function budgetLabel(t:Trip){try{return new Intl.NumberFormat("ru-RU",{style:"currency",currency:t.currency,maximumFractionDigits:2}).format(t.budget)}catch{return t.budget+" "+t.currency}}
export function mutationNeedsRefresh(status:number|null){return status===null||status===0||status===404||status===409||status===422||status>=500}
