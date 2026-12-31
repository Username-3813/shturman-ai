const id=n=>Number.isSafeInteger(n)&&n>0;
const version=n=>Number.isSafeInteger(n)&&n>=0;
const ensure=(condition,message)=>{if(!condition)throw new Error(message);};
const time=t=>typeof t==='string'&&/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(t);
const times=(start,end)=>ensure(time(start)&&time(end)&&start<end,'Укажи корректное начало и конец посещения');
const nonnegative=(value,positive=false)=> {
    const s=String(value??'').trim();
    ensure(/^\d+(?:\.\d{1,2})?$/.test(s),'Укажи сумму с точностью до копеек');
    const n=Number(s);
    ensure(Number.isFinite(n)&&n<=9999999999.99&&(positive?n>0:n>=0),'Недопустимая сумма');
    return n;
};
const v=n=>{ensure(version(n),'Неизвестна версия маршрута');return n;};
const external=s=>{ensure(typeof s==='string'&&/^[A-Za-z0-9_:@.-]{1,128}$/.test(s),'Выбери ID подтверждённого места');return s;};
export function addPlaceBody(routeVersion,externalId,start,end,allowUnverifiedHours=false,allowRevisit=false){
    times(start,end);return {expectedRouteVersion:v(routeVersion),externalId:external(externalId),startTime:start,endTime:end,allowUnverifiedHours:!!allowUnverifiedHours,allowRevisit:!!allowRevisit};
}
export function replacePlaceBody(routeVersion,externalId,allowRevisit=false){
    return {expectedRouteVersion:v(routeVersion),externalId:external(externalId),allowRevisit:!!allowRevisit};
}
export function flagsBody(routeVersion,point,desired){
    const body={expectedRouteVersion:v(routeVersion)};
    for(const k of ['requiredPlace','visited','pinned']){
        if(typeof desired[k]==='boolean'&&desired[k]!==!!point[k]){
            if(k!=='pinned')ensure(point.dgisId&&point.catalogVerifiedAt,'Требуется подтверждённый ID 2ГИС');
            body[k]=desired[k];
        }
    }
    ensure(Object.keys(body).length>1,'Нет изменений');return body;
}
export function scheduleBody(routeVersion,day,values,allowUnverifiedHours=false){
    ensure(!day.restDay,'День отдыха не редактируется');
    const lookup=new Map(day.points.map(p=>[p.id,p]));
    const slots=[],seen=new Set();
    for(const item of values){
        const p=lookup.get(item.pointId);
        ensure(p&&!seen.has(item.pointId),'Посещение не найдено или повторяется');seen.add(item.pointId);
        const changed=item.startTime!==(p.startTime||'')||item.endTime!==(p.endTime||'');
        const fixed=!!item.fixedTime!==!!p.fixedTime;
        if(!changed&&!fixed)continue;
        ensure(!p.visited,'Посещённую точку нельзя изменить');
        if(changed)times(item.startTime,item.endTime);
        slots.push({pointId:p.id,...(changed?{startTime:item.startTime,endTime:item.endTime}:{}),fixedTime:!!item.fixedTime});
    }
    ensure(slots.length>0&&slots.length<=14,'Укажи от 1 до 14 изменённых посещений');
    return {expectedRouteVersion:v(routeVersion),slots,allowUnverifiedHours:!!allowUnverifiedHours};
}
export const canMove=p=>!(p.visited||p.fixedTime||p.visitBooked||p.transportBooked);
export const canReplace=p=>canMove(p)&&!(p.requiredPlace||p.pinned||p.manualTransport||p.transportFromPrevious?.cost!=null);
export function moveBody(routeVersion,days,pointId,targetDayId,position,start,end,allowUnverifiedHours=false){
    times(start,end);
    const from=days.find(d=>d.points.some(p=>p.id===pointId)),to=days.find(d=>d.id===targetDayId);
    ensure(from&&to&&!from.restDay&&!to.restDay,'День или посещение недоступны');
    const p=from.points.find(p=>p.id===pointId);
    ensure(canMove(p),'Посещение защищено');
    const without=day=>day.points.filter(x=>x.id!==pointId).map(x=>({pointId:x.id}));
    const target=without(to);
    ensure(Number.isInteger(position)&&position>=1&&position<=target.length+1&&target.length<14,'Недопустимая позиция');
    target.splice(position-1,0,{pointId,startTime:start,endTime:end});
    return {expectedRouteVersion:v(routeVersion),days:from.id===to.id?[{dayId:to.id,points:target}]:[
        {dayId:from.id,points:without(from)},{dayId:to.id,points:target}],allowUnverifiedHours:!!allowUnverifiedHours};
}
export function restBody(routeVersion,dates,allowedDates,confirmClearDay){
    ensure(Array.isArray(dates)&&new Set(dates).size===dates.length&&dates.every(d=>allowedDates.includes(d)),'Дата вне поездки');
    return {expectedRouteVersion:v(routeVersion),dates:[...dates].sort(),confirmClearDay:!!confirmClearDay};
}
export function dateRange(start,end){
    const list=[];let d=new Date(start+'T00:00:00Z');
    while(!Number.isNaN(d.getTime())&&d.toISOString().slice(0,10)<=end&&list.length<14){list.push(d.toISOString().slice(0,10));d.setUTCDate(d.getUTCDate()+1);}
    return list;
}
export function limitBody(routeVersion,amount){
    return {expectedRouteVersion:v(routeVersion),amount:String(amount??'').trim()===''?null:nonnegative(amount)};
}
export function priceBody(routeVersion,quality,unit,amount,childRate,reference,checkedOn,ageRates=[]){
    ensure(['UNKNOWN','APPROXIMATE','CONFIRMED'].includes(quality),'Укажи достоверность');
    const base={expectedRouteVersion:v(routeVersion),quality};
    if(quality==='UNKNOWN')return {...base,unit:null,amount:null,childRate:null,reference:null,checkedOn:null,ageRates:[]};
    ensure(['PER_PERSON','PER_GROUP'].includes(unit),'Укажи ставку');
    const ref=reference?.trim()||null, date=checkedOn||null;
    ensure(quality!=='CONFIRMED'||(ref&&date),'Для подтверждённой цены нужны источник и дата проверки');
    const child=childRate===''||childRate==null?null:nonnegative(childRate);
    ensure(unit==='PER_PERSON'||(child===null&&ageRates.length===0),'Детские ставки только на человека');
    ensure(child===null||ageRates.length===0,'Укажи общую детскую или возрастные ставки, не одновременно');
    return {...base,unit,amount:nonnegative(amount),childRate:child,reference:ref,checkedOn:date,ageRates};
}
export function expenseBody(routeVersion,{category,amount,note,dayPlanId=null,routePointId=null,articleKind=null,settlesArticle=false,expectedUpdatedAt=null,clearLink=false}){
    ensure(['FOOD','TICKETS','TRANSPORT','ENTERTAINMENT','OTHER'].includes(category),'Укажи категорию');
    ensure(dayPlanId===null||id(dayPlanId),'Недопустимый день');
    if(routePointId!==null)ensure(id(routePointId)&&['VISIT','TRANSPORT'].includes(articleKind)&&!clearLink,'Недопустимая связь расхода');
    else ensure(!settlesArticle&&!articleKind,'Погашение возможно только для плановой статьи');
    return {expectedRouteVersion:v(routeVersion),category,amount:nonnegative(amount,true),note:String(note??'').trim(),
        dayPlanId,routePointId,articleKind,settlesArticle:!!settlesArticle,clearLink:!!clearLink,expectedUpdatedAt};
}
export function expenseDeleteQuery(routeVersion,updatedAt){
    ensure(typeof updatedAt==='string'&&updatedAt.length>0,'Обнови список расходов');
    return '?expectedRouteVersion='+v(routeVersion)+'&expectedUpdatedAt='+encodeURIComponent(updatedAt);
}
