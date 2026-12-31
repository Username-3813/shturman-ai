// Local workflow state only; the server controls jobs, route versions and quota.
const ACTIVE = new Set(['PENDING','RUNNING']);
export const TERMINAL = new Set(['SUCCEEDED','PARTIAL','FAILED','DEAD']);
const STATES = new Set([...ACTIVE,...TERMINAL]);
const VALID_OPERATIONS = new Set(['generate','rebuild']);
const TTL = 24 * 60 * 60 * 1000;
const uncertain = error => !Number.isInteger(error?.status) || error.status === 0 || error.status >= 500 ||
    ['IDEMPOTENCY_CONFLICT','IDEMPOTENCY_IN_PROGRESS'].includes(error?.code || error?.body?.code);
const validId = n => Number.isSafeInteger(n) && n > 0;
const validVersion = n => Number.isSafeInteger(n) && n >= 0;
export const isActive = job => ACTIVE.has(job?.status);
export const protectedPoint = p => p.fixedTime || p.visitBooked || p.transportBooked || p.visited ||
    p.pinned || p.manualTransport || p.requiredPlace || ['USER','EXTERNAL'].includes(p.source);

export class GenerationSession {
    constructor({tripId,get,post,key,storage,now=()=>Date.now()}) {
        this.tripId = String(tripId); this.get=get; this.post=post; this.key=key; this.storage=storage; this.now=now;
        this.latest=null; this.checked=false; this.busy=false; this.pending=null;
        this.storageKey='shturman.generation-pending.'+this.tripId;
        try {
            const saved=JSON.parse(storage?.getItem(this.storageKey)||'null');
            if(saved && VALID_OPERATIONS.has(saved.operation) && saved.body && typeof saved.key==='string' &&
                validVersion(saved.body.expectedRouteVersion) && Number.isFinite(saved.createdAt)) this.pending=saved;
        } catch (_) {}
    }
    get base(){return '/api/v1/trips/'+encodeURIComponent(this.tripId)+'/itinerary';}
    get active(){return isActive(this.latest);}
    get canStart(){return this.checked && !this.busy && !this.pending && !this.active;}
    get canRetry(){return this.checked && !this.busy && !!this.pending && !this.active &&
        this.now()-this.pending.createdAt<TTL && this.now()>=this.pending.createdAt;}
    validate(job) {
        if(!job || !validId(job.jobId) || String(job.tripId)!==this.tripId || !STATES.has(job.status))
            throw new Error('Сервер вернул неизвестное состояние генерации');
        return job;
    }
    mark() {
        try{this.storage?.setItem(this.storageKey,JSON.stringify(this.pending));}catch(_){}
    }
    clear() {
        this.pending=null;
        try{this.storage?.removeItem(this.storageKey);}catch(_){}
    }
    async sync(){
        if(this.busy) return this.latest;
        this.busy=true;
        try {
            const job=await this.get(this.base+'/jobs/latest');
            this.latest=job===null?null:this.validate(job);
            this.checked=true;
            // Another tab or a recovered request has accepted a new task. Never enqueue again automatically.
            if(this.pending && this.latest && this.latest.jobId!==this.pending.baselineJobId)this.clear();
            return this.latest;
        }catch(error){this.checked=false;throw error;}
        finally{this.busy=false;}
    }
    async checkJob(id){
        if(this.busy) return this.latest;
        this.busy=true;
        try{
            const job=this.validate(await this.get('/api/v1/itinerary/jobs/'+id));
            if(job.jobId!==id)throw new Error('Получена другая задача');
            this.latest=job;this.checked=true;return job;
        }catch(error){this.checked=false;throw error;}
        finally{this.busy=false;}
    }
    async start(operation,body){
        if(!VALID_OPERATIONS.has(operation)||!this.canStart)return;
        if(!validVersion(body?.expectedRouteVersion))throw new Error('Неизвестна версия маршрута');
        this.pending={operation,body:JSON.parse(JSON.stringify(body)),key:this.key(),
            baselineJobId:this.latest?.jobId??null,createdAt:this.now()};
        this.mark();
        return this.retry();
    }
    async retry(){
        if(!this.canRetry)return;
        this.busy=true;
        const {operation,body,key}=this.pending;
        try{
            const job=this.validate(await this.post(this.base+'/'+operation,body,{retry:false,headers:{'Idempotency-Key':key}}));
            this.latest=job;this.clear();return job;
        }catch(error){
            if(!uncertain(error))this.clear();
            // Always read current state before the next action, even for an HTTP 409.
            this.checked=false;throw error;
        }finally{this.busy=false;}
    }
    abandon(){if(this.checked&&!this.busy&&!this.active)this.clear();}
}

export function generationRequest(trip,days,pace,individual){
    if(!['SLOW','MODERATE','INTENSE','INDIVIDUAL'].includes(pace)||!validVersion(trip.version))
        throw new Error('Проверь темп и версию поездки');
    const preferences={pace};
    if(pace==='INDIVIDUAL'){
        if(!individual||!Number.isInteger(individual.maxPointsPerDay)||individual.maxPointsPerDay<1||individual.maxPointsPerDay>14||
            !Number.isInteger(individual.bufferMinutes)||individual.bufferMinutes<0||individual.bufferMinutes>60||
            !Number.isInteger(individual.maxTransferMinutes)||individual.maxTransferMinutes<5||individual.maxTransferMinutes>120)
            throw new Error('Проверь настройки индивидуального темпа');
        preferences.paceSettings=individual;
    }
    return {regenerate:days.length>0,expectedRouteVersion:trip.version,preferences};
}
export function rebuildRequest(trip,days,selected){
    const allowed=new Set(days.filter(d=>!d.restDay).map(d=>d.id));
    if(!validVersion(trip.version)||!Array.isArray(selected)||selected.length<1||selected.length>14||
        new Set(selected).size!==selected.length||selected.some(id=>!validId(id)||!allowed.has(id)))
        throw new Error('Выбери дни текущего маршрута (не дни отдыха)');
    return {expectedRouteVersion:trip.version,dayIds:selected};
}
export function hoursRequest(proposal,selected){
    const allowed=new Set((proposal?.points||[]).map(p=>p.pointId));
    const max=Math.min(6,Number(proposal?.maxPoints)||0);
    if(!validVersion(proposal?.routeVersion)||!Array.isArray(selected)||selected.length<1||selected.length>max||
        new Set(selected).size!==selected.length||selected.some(id=>!validId(id)||!allowed.has(id)))
        throw new Error('Выбери от 1 до '+max+' посещений из текущего списка');
    return {expectedRouteVersion:proposal.routeVersion,pointIds:selected,confirm:true};
}
export function hoursLabel(status){
    const labels={VERIFIED:'Часы совпадают с посещением',WORKING_HOURS_MISMATCH:'Часы не совпадают с посещением',
        OPENING_HOURS_UNKNOWN:'Часы неизвестны',DATA_STALE:'Часы устарели','DATA_STALE: LIMIT':'Не обновлено: лимит',
        'DATA_STALE: CATALOG_NOT_FOUND':'Не найдено в каталоге','DATA_STALE: CATALOG_CHANGED':'Карточка каталога изменилась',
        'DATA_STALE: OPENING_HOURS_UNKNOWN':'2ГИС не вернул часы'};
    return labels[status]||'Данные не подтверждены';
}
