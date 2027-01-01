import {CatalogError,routeUuid,validatePage,paces,type Card} from "./public-routes-api.ts";
export const placeTypes={ATTRACTION:"Достопримечательность",EVENT:"Событие",FOOD:"Питание",TRANSPORT:"Транспорт",WALK:"Прогулка",SHOPPING:"Покупки",CUSTOM:"Другое"} as const;
export type Place={dgisId:string;name:string;type:keyof typeof placeTypes};
export type Day={dayNumber:number;places:Place[]};
export type Detail={card:Card;days:Day[]};
export const reasons={PERSONAL_DATA:"Персональные данные",INACCURATE:"Неточная информация",INAPPROPRIATE:"Неподходящее содержание",RIGHTS:"Нарушение прав",OTHER:"Другая причина"} as const;
export const reportStatuses={OPEN:"На рассмотрении",DISMISSED:"Отклонена",HIDDEN:"Публикация скрыта"} as const;
export type Report={id:string;publicationId:string;reason:keyof typeof reasons;details:string|null;status:keyof typeof reportStatuses;createdAt:string;decidedAt:string|null};
export const transports={WALK:"Пешком",PUBLIC_TRANSPORT:"Общественный транспорт",TAXI:"Такси",CARSHARING:"Каршеринг",COMBINED:"Смешанный"} as const;
export type CopyFields={title:string;startDate:string;endDate:string;budget:string;adultsCount:string;childrenCount:string;pace:string;interests:string;transportPreference:string;applyTravelerProfileDefaults:boolean;maxDailyWalkingKm:string};
export type CopyBody={title:string;startDate:string;endDate:string;budget:number;adultsCount:number;childrenCount:number;pace?:string;interests?:string[];transportPreference?:string;applyTravelerProfileDefaults:boolean;maxDailyWalkingKm?:number};
export type CopyResult={tripId:number;routeVersion:number};
export const own=(o:object,v:string)=>Object.prototype.hasOwnProperty.call(o,v);
const object=(v:unknown):v is Record<string,unknown>=>!!v&&typeof v==="object"&&!Array.isArray(v);
const validDateTime=(v:unknown):v is string=>typeof v==="string"&&Number.isFinite(Date.parse(v));
const integer=(v:unknown,min:number,max:number)=>typeof v==="number"&&Number.isSafeInteger(v)&&v>=min&&v<=max;
export function publicRoutePath(id:string){if(!routeUuid.test(id))throw Error("Некорректный адрес публикации.");return "/api/v1/public-routes/"+id;}
export function validReturnPath(raw:string|null){return raw&&raw.startsWith("/routes/")&&routeUuid.test(raw.slice(8))?raw:null;}
export function validateDetail(data:unknown,id:string):Detail{
 if(!object(data)||!Array.isArray(data.days))throw new CatalogError("invalid","Сервер вернул некорректный снимок маршрута.");
 const card=validatePage({content:[data.card],page:0,size:1,hasNext:false},0,1).content[0];if(card.id.toLowerCase()!==id.toLowerCase())throw new CatalogError("invalid","Сервер вернул другой маршрут.");
 const days:Day[]=[];let previous=0;
 for(const d of data.days){if(!object(d)||!integer(d.dayNumber,1,card.durationDays)||Number(d.dayNumber)<=previous||!Array.isArray(d.places)||d.places.length>300)throw new CatalogError("invalid","Некорректные дни публикации.");
  previous=Number(d.dayNumber);
  const places=d.places.map((p:unknown)=>{if(!object(p)||typeof p.name!=="string"||!p.name.trim()||p.name.length>500||typeof p.dgisId!=="string"||!p.dgisId.trim()||p.dgisId.length>128||typeof p.type!=="string"||!own(placeTypes,p.type))throw new CatalogError("invalid","Некорректная остановка в публикации.");return {dgisId:p.dgisId,name:p.name,type:p.type as Place["type"]}});
  days.push({dayNumber:previous,places});
 }return {card,days};
}
export function validateCard(data:unknown,id:string):Card{const card=validatePage({content:[data],page:0,size:1,hasNext:false},0,1).content[0];if(card.id.toLowerCase()!==id.toLowerCase())throw new CatalogError("invalid","Сервер вернул другой маршрут.");return card;}
export function validateReport(data:unknown,id:string):Report{
 if(!object(data)||typeof data.id!=="string"||!routeUuid.test(data.id)||typeof data.publicationId!=="string"||data.publicationId.toLowerCase()!==id.toLowerCase()||typeof data.reason!=="string"||!own(reasons,data.reason)||typeof data.status!=="string"||!own(reportStatuses,data.status)||!(data.details==null||(typeof data.details==="string"&&data.details.length<=500))||!validDateTime(data.createdAt)||!(data.decidedAt==null||validDateTime(data.decidedAt)))throw new CatalogError("invalid","Сервер вернул некорректную жалобу.");
 return {...data,details:data.details??null,decidedAt:data.decidedAt??null} as Report;
}
export function copyDefaults(card:Card):CopyFields{return {title:card.title,startDate:"",endDate:"",budget:"",adultsCount:"1",childrenCount:"0",pace:"",interests:"",transportPreference:"",applyTravelerProfileDefaults:false,maxDailyWalkingKm:""}}
const safeDate=(s:string)=>/^\d{4}-\d{2}-\d{2}$/.test(s)&&Number.isFinite(Date.parse(s+"T00:00:00Z"))&&new Date(s+"T00:00:00Z").toISOString().slice(0,10)===s;
const parseIntField=(s:string,min:number,max:number,label:string)=>{const n=Number(s);if(!/^\d+$/.test(s)||!integer(n,min,max))throw Error(label);return n};
export function buildCopyBody(f:CopyFields):CopyBody{
 const title=f.title.trim();if(!title||title.length>255)throw Error("Название обязательно, не более 255 символов.");
 if(!safeDate(f.startDate)||!safeDate(f.endDate))throw Error("Укажи даты начала и окончания.");
 const duration=(Date.parse(f.endDate)-Date.parse(f.startDate))/86400000+1;if(duration<1||duration>14)throw Error("Продолжительность поездки от 1 до 14 дней.");
 const b=f.budget.trim().replace(",",".");if(!/^\d{1,10}(?:\.\d{1,2})?$/.test(b)||!Number.isFinite(Number(b)))throw Error("Укажи бюджет всей группы, от нуля, не более двух знаков после запятой.");
 const adults=parseIntField(f.adultsCount,1,20,"От 1 до 20 взрослых."),children=parseIntField(f.childrenCount,0,19,"От 0 до 19 детей.");if(adults+children>20)throw Error("В группе не больше 20 человек.");
 if(f.pace&&!own(paces,f.pace))throw Error("Неизвестный темп.");
 if(f.transportPreference&&!own(transports,f.transportPreference))throw Error("Неизвестный транспорт.");
 const interests=f.interests.split(",").map(s=>s.trim()).filter(Boolean);if(interests.length>20||interests.some(s=>s.length>50))throw Error("До 20 интересов, каждый до 50 символов.");
 const walking=f.maxDailyWalkingKm?parseIntField(f.maxDailyWalkingKm,1,50,"Пешком от 1 до 50 км в день."):undefined;
 return {title,startDate:f.startDate,endDate:f.endDate,budget:Number(b),adultsCount:adults,childrenCount:children,...(f.pace?{pace:f.pace}:{}),...(interests.length?{interests:[...new Set(interests)]}:{}),...(f.transportPreference?{transportPreference:f.transportPreference}:{}),applyTravelerProfileDefaults:f.applyTravelerProfileDefaults,...(walking?{maxDailyWalkingKm:walking}:{})};
}
export function validateCopyResult(value:unknown):CopyResult{if(!object(value)||!integer(value.tripId,1,Number.MAX_SAFE_INTEGER)||!integer(value.routeVersion,0,Number.MAX_SAFE_INTEGER))throw new CatalogError("invalid","Ответ о создании поездки не подтверждён.");return {tripId:Number(value.tripId),routeVersion:Number(value.routeVersion)}}
export function buildReport(reason:string,details:string){if(!own(reasons,reason))throw Error("Выбери причину жалобы.");const value=details.trim();if(value.length>500||/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f-\x9f]/.test(value))throw Error("Описание жалобы до 500 символов без управляющих символов.");return {reason:reason as keyof typeof reasons,details:value||null};}
export type CopyAttempt={key:string;createdAt:number;body:CopyBody};
export const copyKey=(id:string)=>"shturman-public-copy:"+id;
export function canReplayCopy(attempt:CopyAttempt,now=Date.now()){return routeUuid.test(attempt.key)&&now-attempt.createdAt>=0&&now-attempt.createdAt<23*60*60*1000;}
