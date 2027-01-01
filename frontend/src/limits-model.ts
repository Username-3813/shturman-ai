export const limitsPath="/api/v1/limits";
export const quotaTypes=["FULL_GENERATION","PARTIAL_REBUILD","AI_CHAT","GROUP_CHAT","PLACE_SEARCH","PACKING","WEATHER_ADVICE","PDF_EXPORT","PUBLICATION","PUBLICATION_SUBMISSION","PUBLICATION_REPORT"] as const;
export type Quota={type:string;label:string;usedDay:number;limitDay:number;remainingDay:number;usedMonth:number|null;limitMonth:number|null;remainingMonth:number|null;reserveRemaining:number;resetAtUtc:string;summary:string;warnings:string[]};
export type GenerationState={attemptsUsed:number;attemptsLimit:number;resultsApplied:number;activeReservations:number;occupiedResultSlots:number;resultLimit:number;legacyOccupiedSlots:number};
export type MyLimits={resetAtLocal:string;resetAtUtc:string;travelReserveActive:boolean;quotas:Quota[];fullGeneration:GenerationState};
const invalid=()=>new Error("Сервер вернул неполные или некорректные данные лимитов.");
function object(v:unknown):Record<string,unknown>{if(!v||typeof v!=="object"||Array.isArray(v))throw invalid();return v as Record<string,unknown>}
function count(v:unknown):number{if(typeof v!=="number"||!Number.isSafeInteger(v)||v<0)throw invalid();return v}
function text(v:unknown):string{if(typeof v!=="string"||!v.trim())throw invalid();return v}
function instant(v:unknown):string{const s=text(v);if(!/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z$/.test(s)||!Number.isFinite(Date.parse(s)))throw invalid();return s}
export const russianAI=(s:string)=>s.replace(/\bAI\b/gi,"ИИ");
export const supportsReserve=(type:string)=>type==="PARTIAL_REBUILD"||type==="AI_CHAT";
export function quotaFrom(value:unknown):Quota{
 const x=object(value);const type=text(x.type),label=text(x.label),usedDay=count(x.usedDay),limitDay=count(x.limitDay),remainingDay=count(x.remainingDay);
 if(remainingDay!==Math.max(0,limitDay-usedDay))throw invalid();
 const month=[x.usedMonth,x.limitMonth,x.remainingMonth];const absent=month.every(v=>v===null);
 if(!absent&&month.some(v=>v===null))throw invalid();
 const usedMonth=absent?null:count(x.usedMonth),limitMonth=absent?null:count(x.limitMonth),remainingMonth=absent?null:count(x.remainingMonth);
 if(limitMonth!==null&&remainingMonth!==Math.max(0,limitMonth-usedMonth!))throw invalid();
 if(!Array.isArray(x.warnings))throw invalid();
 return {type,label,usedDay,limitDay,remainingDay,usedMonth,limitMonth,remainingMonth,reserveRemaining:count(x.reserveRemaining),resetAtUtc:instant(x.resetAtUtc),summary:text(x.summary),warnings:x.warnings.map(text)};
}
export function limitsFrom(value:unknown):MyLimits{
 const x=object(value),g=object(x.fullGeneration);
 if(typeof x.travelReserveActive!=="boolean"||!Array.isArray(x.quotas))throw invalid();
 const quotas=x.quotas.map(quotaFrom);const keys=new Set(quotas.map(q=>q.type));
 if(keys.size!==quotas.length||quotaTypes.some(t=>!keys.has(t)))throw invalid();
 const fullGeneration={attemptsUsed:count(g.attemptsUsed),attemptsLimit:count(g.attemptsLimit),resultsApplied:count(g.resultsApplied),activeReservations:count(g.activeReservations),occupiedResultSlots:count(g.occupiedResultSlots),resultLimit:count(g.resultLimit),legacyOccupiedSlots:count(g.legacyOccupiedSlots)};
 return {resetAtLocal:text(x.resetAtLocal),resetAtUtc:instant(x.resetAtUtc),travelReserveActive:x.travelReserveActive,quotas,fullGeneration};
}
export function meter(used:number,limit:number,remaining:number){
 const percent=limit===0?null:Math.min(100,Math.floor(used*100/limit));
 const tone=remaining===0?"exhausted":percent!==null&&percent>=80?"warning":"normal";
 return {used,limit,remaining,percent,tone} as const;
}
export function reserveInfo(q:Quota,active:boolean){
 if(!supportsReserve(q.type)&&q.reserveRemaining===0)return null;
 return {remaining:q.reserveRemaining,available:active&&q.reserveRemaining>0,text:!active?"Резерв недоступен вне дат активной поездки":q.reserveRemaining===0?"Резерв исчерпан":"Резерв действует в даты активной поездки"};
}
export function utcTime(s:string){return new Intl.DateTimeFormat("ru-RU",{dateStyle:"medium",timeStyle:"short",timeZone:"UTC"}).format(new Date(s))+" UTC"}
export function localTime(s:string){return new Intl.DateTimeFormat("ru-RU",{dateStyle:"medium",timeStyle:"short"}).format(new Date(s))}

export function quotaSummary(q:Quota,active:boolean){
 if(q.type!=="PUBLICATION"&&q.limitDay===0)return "Суточный лимит: 0. Доступность проверяет сервер.";
 if(!active&&supportsReserve(q.type)&&q.remainingDay===0&&q.reserveRemaining>0)return "Суточный лимит исчерпан. Резерв сейчас недоступен.";
 return russianAI(q.summary);
}
export function quotaWarning(q:Quota,warning:string,active:boolean){
 const value=russianAI(warning);
 if(supportsReserve(q.type)&&value.includes("доступен резерв путешественника")&&(!active||q.reserveRemaining===0))return value+" — "+(!active?"резерв сейчас не активен":"остаток резерва исчерпан");
 return value;
}
