import {tripId,type Trip,tripStatuses} from "./trips-model.ts";
import {generationRequest,rebuildRequest,protectedPoint} from "../../src/main/resources/static/js/views/generation-session.js";
export const paces={SLOW:"Спокойный",MODERATE:"Умеренный",INTENSE:"Насыщенный",INDIVIDUAL:"Индивидуальный"} as const;
export type Pace=keyof typeof paces;
export const transportNames:Record<string,string>={WALK:"Пешком",METRO:"Метро",BUS:"Автобус",TROLLEY:"Троллейбус",TRAM:"Трамвай",TAXI:"Такси",CAR:"Автомобиль",TRAIN:"Поезд",BIKE:"Велосипед",OTHER:"Другой транспорт"};
export const pointNames:Record<string,string>={ATTRACTION:"Достопримечательность",EVENT:"Событие",FOOD:"Питание",TRANSPORT:"Транспорт",WALK:"Прогулка",SHOPPING:"Покупки",CUSTOM:"Своя точка"};
export type Price={quality:string;unit:string;childRate:number|null;source:string|null;reference:string|null;checkedOn:string|null;currency:string;ageRates:unknown[]};
export type Leg={mode:string;minutes:number|null;cost:number|null;note:string|null;price:Price};
export type Point={id:number;dayId:number;type:string;name:string;description:string|null;address:string|null;latitude:number|null;longitude:number|null;startTime:string|null;endTime:string|null;durationMinutes:number|null;transportFromPrevious:Leg|null;costEstimate:number|null;orderIndex:number;source:string;version:number;dgisId:string|null;catalogVerifiedAt:string|null;requiredPlace:boolean;visited:boolean;openingHoursChecked:boolean;openingHoursVerifiedAt:string|null;openingHoursStatus:string|null;pinned:boolean;manualTransport:boolean;exposure:string;visitPrice:Price;visitBooked:boolean;transportBooked:boolean;fixedTime:boolean};
export type Day={id:number;tripId:number;dayNumber:number;date:string;title:string|null;summary:string|null;points:Point[];restDay:boolean;version:number;weather:unknown};
export type Itinerary={tripId:number;tripStatus:keyof typeof tripStatuses;days:Day[];warnings:string[]};
export type Job={jobId:number;tripId:number;status:"PENDING"|"RUNNING"|"SUCCEEDED"|"PARTIAL"|"FAILED"|"DEAD";jobType:"FULL"|"PARTIAL";selectionMode:string|null;plannerProfileVersion:number|null;warnings:string[];attemptCount?:number;errorMessage?:string|null;nextAttemptAt?:string|null};
const invalid=()=>new Error("Сервер вернул неполные данные маршрута.");
function obj(v:unknown){if(!v||typeof v!=="object"||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function s(v:unknown){if(typeof v!=="string"||!v.trim())throw invalid();return v}
function n(v:unknown){if(typeof v!=="number"||!Number.isFinite(v))throw invalid();return v}
function count(v:unknown){if(typeof v!=="number"||!Number.isSafeInteger(v)||v<0)throw invalid();return v}
function optString(v:unknown){return v===null?null:typeof v==="string"?v:(()=>{throw invalid()})()}
function optNumber(v:unknown){return v===null?null:n(v)}
function optCount(v:unknown){return v===null?null:count(v)}
function flag(v:unknown){if(typeof v!=="boolean")throw invalid();return v}
function strings(v:unknown){if(!Array.isArray(v)||v.some(x=>typeof x!=="string"))throw invalid();return v as string[]}
function date(v:unknown){const t=s(v);if(!/^\d{4}-\d{2}-\d{2}$/.test(t)||!Number.isFinite(Date.parse(t))||new Date(t).toISOString().slice(0,10)!==t)throw invalid();return t}
function time(v:unknown){if(v===null)return null;const t=s(v);if(!/^(?:[01]\d|2[0-3]):[0-5]\d(?::[0-5]\d)?$/.test(t))throw invalid();return t.slice(0,5)}
function price(v:unknown):Price{const p=obj(v);if(!["UNKNOWN","CONFIRMED","APPROXIMATE"].includes(String(p.quality))||!["PER_PERSON","PER_GROUP"].includes(String(p.unit))||!Array.isArray(p.ageRates))throw invalid();return {quality:s(p.quality),unit:s(p.unit),childRate:optNumber(p.childRate),source:optString(p.source),reference:optString(p.reference),checkedOn:optString(p.checkedOn),currency:s(p.currency),ageRates:p.ageRates}}
function leg(v:unknown):Leg|null{if(v===null)return null;const l=obj(v);return {mode:s(l.mode),minutes:optCount(l.minutes),cost:optNumber(l.cost),note:optString(l.note),price:price(l.price)}}
export function pointFrom(v:unknown,dayId:number):Point{
 const p=obj(v);if(p.dayId!==dayId)throw invalid();const ci=optNumber(p.costEstimate);if(ci!==null&&ci<0)throw invalid();
 return {id:tripId(p.id),dayId, type:s(p.type),name:s(p.name),description:optString(p.description),address:optString(p.address),latitude:optNumber(p.latitude),longitude:optNumber(p.longitude),startTime:time(p.startTime),endTime:time(p.endTime),durationMinutes:optCount(p.durationMinutes),transportFromPrevious:leg(p.transportFromPrevious),costEstimate:ci,orderIndex:tripId(p.orderIndex),source:s(p.source),version:count(p.version),dgisId:optString(p.dgisId),catalogVerifiedAt:optString(p.catalogVerifiedAt),requiredPlace:flag(p.requiredPlace),visited:flag(p.visited),openingHoursChecked:flag(p.openingHoursChecked),openingHoursVerifiedAt:optString(p.openingHoursVerifiedAt),openingHoursStatus:optString(p.openingHoursStatus),pinned:flag(p.pinned),manualTransport:flag(p.manualTransport),exposure:s(p.exposure),visitPrice:price(p.visitPrice),visitBooked:flag(p.visitBooked),transportBooked:flag(p.transportBooked),fixedTime:flag(p.fixedTime)};
}
export function itineraryFrom(v:unknown,id:number):Itinerary{
 const x=obj(v);if(x.tripId!==id||typeof x.tripStatus!=="string"||!Object.hasOwn(tripStatuses,x.tripStatus)||!Array.isArray(x.days))throw invalid();
 const days=x.days.map(value=>{const d=obj(value),dayId=tripId(d.id);if(d.tripId!==id||!Array.isArray(d.points))throw invalid();const points=d.points.map(p=>pointFrom(p,dayId));if(new Set(points.map(p=>p.id)).size!==points.length||points.some((p,i)=>i>0&&p.orderIndex<=points[i-1].orderIndex))throw invalid();return {id:dayId,tripId:id,dayNumber:tripId(d.dayNumber),date:date(d.date),title:optString(d.title),summary:optString(d.summary),points,restDay:flag(d.restDay),version:count(d.version),weather:d.weather}});if(new Set(days.map(d=>d.id)).size!==days.length||new Set(days.map(d=>d.dayNumber)).size!==days.length||days.some((d,i)=>i>0&&d.dayNumber<=days[i-1].dayNumber))throw invalid();
 return {tripId:id,tripStatus:x.tripStatus as Itinerary["tripStatus"],days,warnings:strings(x.warnings)};
}
export function jobFrom(v:unknown,id:number):Job{
 const x=obj(v);if(x.tripId!==id||!["PENDING","RUNNING","SUCCEEDED","PARTIAL","FAILED","DEAD"].includes(String(x.status))||!["FULL","PARTIAL"].includes(String(x.jobType)))throw invalid();
 return {jobId:tripId(x.jobId),tripId:id,status:x.status as Job["status"],jobType:x.jobType as Job["jobType"],selectionMode:optString(x.selectionMode),plannerProfileVersion:x.plannerProfileVersion===null?null:count(x.plannerProfileVersion),warnings:strings(x.warnings),attemptCount:x.attemptCount===undefined?undefined:count(x.attemptCount),errorMessage:x.errorMessage===undefined?undefined:optString(x.errorMessage),nextAttemptAt:x.nextAttemptAt===undefined?undefined:optString(x.nextAttemptAt)};
}
export const isActive=(j:Job|null)=>j?.status==="PENDING"||j?.status==="RUNNING";
export const canEdit=(trip:Trip)=>trip.myRole==="OWNER"&&["DRAFT","PLANNING","READY","ACTIVE"].includes(trip.status);
export const protectedVisit=(p:Point)=>Boolean(protectedPoint(p));
export const hasProtected=(days:Day[])=>days.some(d=>d.points.some(protectedVisit));
export function generationBody(trip:Trip,days:Day[],pace:Pace,individual:{maxPointsPerDay:number;bufferMinutes:number;maxTransferMinutes:number},useProfile:boolean){
 if(!canEdit(trip)||hasProtected(days))throw Error("Полная генерация недоступна: есть защищённые посещения или нет права редактирования.");
 return {...generationRequest(trip,days,pace,individual),useTravelerProfile:useProfile};
}
export function partialBody(trip:Trip,days:Day[],selected:number[],useProfile:boolean){if(!canEdit(trip))throw Error("Нет права редактирования.");return {...rebuildRequest(trip,days,selected),useTravelerProfile:useProfile}}
export function duration(minutes:number|null){if(minutes===null)return "Время неизвестно";const h=Math.floor(minutes/60),m=minutes%60;return [h?h+" ч":"",m?m+" мин":""].filter(Boolean).join(" ")||"0 мин"}
export function rub(value:number|null,priceInfo:Price){if(value===null||priceInfo.quality==="UNKNOWN")return "Цена неизвестна";const amount=value.toLocaleString("ru-RU",{maximumFractionDigits:2});return amount+" "+(priceInfo.currency==="RUB"?"₽":priceInfo.currency)+(priceInfo.unit==="PER_GROUP"?" за группу":" за взрослого")+(priceInfo.quality==="APPROXIMATE"?" · оценка":"")}
export function coords(p:Point):[number,number]|null{return p.latitude===null||p.longitude===null||Math.abs(p.latitude)>90||Math.abs(p.longitude)>180?null:[p.longitude,p.latitude]}
export type Marker={point:Point;day:Day;position:[number,number];number:number};
export function mapModel(days:Day[],selected:number|"all"){
 const markers:Marker[]=[],missing:Point[]=[],links:{from:Marker;to:Marker}[]=[];
 for(const d of days){if(selected!=="all"&&d.dayNumber!==selected)continue;let prev:Marker|null=null;
 for(const p of d.points){const position=coords(p);if(!position){missing.push(p);prev=null;continue}const m={point:p,day:d,position,number:p.orderIndex};markers.push(m);if(prev&&p.transportFromPrevious?.mode)links.push({from:prev,to:m});prev=m;}}
 return {markers,missing,links};
}
export function fit(markers:Marker[],w=850,h=560){
 if(!markers.length)return null;const xs=markers.map(m=>m.position[0]),ys=markers.map(m=>m.position[1]),cx=(Math.min(...xs)+Math.max(...xs))/2,cy=(Math.min(...ys)+Math.max(...ys))/2,f=Math.max(.01,Math.cos(cy*Math.PI/180)),spanX=Math.max(...xs)-Math.min(...xs),spanY=Math.max(...ys)-Math.min(...ys),scale=Math.min((w-200)/Math.max(spanX*f,.0001),(h-160)/Math.max(spanY,.0001));
 return {center:[cx,cy] as [number,number],span:Math.max(spanX,spanY),project:([x,y]:[number,number])=>[w/2+(x-cx)*f*scale,h/2-(y-cy)*scale] as [number,number]};
}
