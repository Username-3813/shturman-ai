const ensure=(value,message)=>{if(!value)throw Error(message);};
const version=n=>{ensure(Number.isSafeInteger(n)&&n>=0,'Неизвестна версия маршрута');return n;};
const time=t=>typeof t==='string'&&/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(t);
const optionalTime=t=>{ensure(!t||time(t),'Укажи время ЧЧ:ММ');return t||null;};
const integer=(x,min,max,label)=>{ensure(String(x??'').trim()!=='','Укажи '+label);const n=Number(x);ensure(Number.isInteger(n)&&n>=min&&n<=max,'Недопустимое значение: '+label);return n;};
const text=(value,max)=>{const s=String(value??'').trim();ensure(s.length<=max&&!/[\x00-\x1f\x7f]/.test(s),'Некорректный текст');return s||null;};
function coord(s,max){s=String(s??'').trim();ensure(/^-?\d+(?:\.\d{1,8})?$/.test(s),'Укажи координаты с точностью до 8 знаков');const n=Number(s);ensure(Math.abs(n)<=max,'Координата вне диапазона');return n;}
function position(p){return {latitude:coord(p.latitude,90),longitude:coord(p.longitude,180),label:text(p.label,255)};}
function endpoint(p,t){if(!p?.enabled)return null;ensure(t,'Укажи время для заданного пункта');return {position:position(p),reserveMinutes:integer(p.reserveMinutes,0,360,'запас минут')};}
const isoDate=x=>typeof x==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(x);
export function logisticsBody(routeVersion,trip,arrivalTime,departureTime,arrival,departure,stays,legacy=false){
    const a=optionalTime(arrivalTime),d=optionalTime(departureTime);
    if(trip.startDate===trip.endDate&&a&&d)ensure(a<d,'Отъезд должен быть после прибытия');
    ensure(Array.isArray(stays)&&stays.length<=14,'Не более 14 ночёвок');
    const nights=stays.map(s=>{
        ensure(isoDate(s.nightFrom)&&isoDate(s.nightUntil)&&trip.startDate<=s.nightFrom&&s.nightFrom<s.nightUntil&&s.nightUntil<=trip.endDate,'Ночёвка должна быть внутри дат поездки');
        return {nightFrom:s.nightFrom,nightUntil:s.nightUntil,position:position(s),startNextMorning:!!s.startNextMorning,returnInEvening:!!s.returnInEvening};
    }).sort((x,y)=>x.nightFrom.localeCompare(y.nightFrom));
    for(let i=1;i<nights.length;i++)ensure(nights[i-1].nightUntil<=nights[i].nightFrom,'Ночёвки не должны пересекаться');
    const from=endpoint(arrival,a),to=endpoint(departure,d);
    ensure(!legacy||(!from&&!to&&!nights.length),'Прежний режим нельзя совмещать с заданными пунктами');
    return {expectedRouteVersion:version(routeVersion),arrivalTime:a,departureTime:d,logistics:legacy?null:{arrival:from,departure:to,stays:nights}};
}
export function dailyBody(routeVersion,childCount,ages,meals,reset=false){
    if(reset)return {expectedRouteVersion:version(routeVersion),settings:null};
    ensure(ages.length===childCount&&ages.length<=19,'Укажи возраст каждого ребёнка или оставь неизвестным');
    ensure(meals.length<=3&&new Set(meals.map(m=>m.kind)).size===meals.length,'Повтор приёма пищи');
    const children=ages.map(age=>({age:String(age??'').trim()===''?null:integer(age,0,17,'возраст ребёнка')}));
    const normalized=meals.map(m=>{
        ensure(['BREAKFAST','LUNCH','DINNER'].includes(m.kind)&&['VENUE','BREAK','SKIP'].includes(m.mode),'Некорректный режим питания');
        const durationMinutes=integer(m.durationMinutes,10,180,'длительность');
        const start=optionalTime(m.windowStart),end=optionalTime(m.windowEnd);
        const minutes=t=>Number(t.slice(0,2))*60+Number(t.slice(3,5));
        ensure(start&&end&&minutes(end)-minutes(start)>=durationMinutes,'Недостаточное окно питания');
        let averagePerPerson=null;
        if(String(m.averagePerPerson??'').trim()!==''){
            ensure(/^\d+(?:\.\d{1,2})?$/.test(String(m.averagePerPerson))&&Number(m.averagePerPerson)<=100000,'Недопустимый средний чек');
            averagePerPerson=Number(m.averagePerPerson);
        }
        return {kind:m.kind,mode:m.mode,windowStart:start,windowEnd:end,durationMinutes,averagePerPerson,preferences:text(m.preferences,300)};
    });
    const active=normalized.filter(m=>m.mode!=='SKIP').sort((a,b)=>a.windowStart.localeCompare(b.windowStart));
    for(let i=1;i<active.length;i++)ensure(active[i-1].windowEnd<=active[i].windowStart,'Окна еды пересекаются');
    return {expectedRouteVersion:version(routeVersion),settings:{children,meals:normalized}};
}
export function bookingBody(routeVersion,people,details,release=false,old=null){
    if(!details){ensure(!old||release,'Подтверди снятие защиты');return {expectedRouteVersion:version(routeVersion),booking:null,confirmRelease:!!release};}
    ensure(['TICKET','RESERVATION'].includes(details.kind)&&['RESERVED','PURCHASED'].includes(details.status),'Укажи тип и статус');
    ensure(old?.status!=='PURCHASED'||details.status==='PURCHASED'||release,'Подтверди изменение статуса оплаченного билета');
    return {expectedRouteVersion:version(routeVersion),booking:{kind:details.kind,status:details.status,quantity:integer(details.quantity,1,people,'количество'),
        provider:text(details.provider,120),reference:text(details.reference,120),note:text(details.note,500)},confirmRelease:!!release};
}
export function weatherConfirmable(preview,tripVersion,now=Date.now()){
    return !!(preview?.previewId&&preview.routeVersion===tripVersion&&preview.forecastAvailable===true&&
        Array.isArray(preview.alternatives)&&preview.alternatives.length>0&&Number.isFinite(Date.parse(preview.expiresAt))&&Date.parse(preview.expiresAt)>now);
}
