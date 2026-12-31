import {CLS,esc,modal,showFormError} from '../ui.js';
import {editingAvailable,saveManual,openPlaceSearch} from './places.js';
import {flagsBody,scheduleBody,moveBody,restBody,dateRange,canMove,canReplace} from './manual-editing.js';

const error='<p data-form-error class="hidden rounded-xl bg-rose-50 p-3 text-rose-700"></p>';
const submit=label=>'<button type="submit" class="'+CLS.btn+' '+CLS.primary+'">'+esc(label)+'</button>';
const btn=(action,id,label)=>'<button type="button" class="rounded-lg border px-2 py-1 text-xs text-brand-700" data-manual="'+action+'" data-id="'+esc(id)+'">'+esc(label)+'</button>';
const checked=b=>b?' checked':'';
const checkbox=(name,text,check=false,disabled=false)=>'<label class="flex items-center gap-2 text-sm"><input type="checkbox" name="'+name+'"'+checked(check)+(disabled?' disabled':'')+'> '+esc(text)+'</label>';
const localTime=(name,value)=>'<input class="'+CLS.input+'" name="'+name+'" type="time" value="'+esc(value||'')+'">';
export function dayActions(day,ctx){
    if(!ctx.editable)return '';
    return '<div class="flex flex-wrap gap-2 p-3 border-b">'+(!day.restDay?btn('add',day.id,'Добавить место')+
        (day.points.some(p=>!p.visited)?btn('schedule',day.id,'Расписание'):''):'')+
        btn('rest',day.id,day.restDay?'Отменить отдых':'Дни отдыха')+'</div>';
}
export function pointActions(point,ctx){
    if(!ctx.editable)return '';
    return '<div class="mt-2 flex flex-wrap gap-1">'+btn('flags',point.id,'Отметки')+
        (canMove(point)?btn('move',point.id,'Перенести / переставить'):'')+(canReplace(point)?btn('replace',point.id,'Заменить место'):'')+'</div>';
}
function attachForm(ctx,m,version,method,path,body,success){
    const form=m.root.querySelector('form');
    form.addEventListener('submit',async e=>{
        e.preventDefault();if(!editingAvailable(ctx)||!form.reportValidity())return;
        if(ctx.trip.version!==version){showFormError(form,'Маршрут изменился. Открой форму заново.');return;}
        try{await saveManual(ctx,method,path,body(form),m,form,form.querySelector('button[type="submit"]'),success);}
        catch(error){showFormError(form,error.message);}
    });
}
function flagsModal(ctx,p){
    const version=ctx.trip.version,base='/api/v1/trips/'+ctx.id;
    const verified=!!(p.dgisId&&p.catalogVerifiedAt);
    const m=modal({title:'Отметки: '+p.name,body:'<form class="space-y-3"><p class="text-sm">Отметки защищают посещение при дальнейшей генерации. Для посещённого и обязательного места требуется ID 2ГИС.</p>'+
        checkbox('requiredPlace','Обязательное место',p.requiredPlace,!verified)+checkbox('visited','Уже посещено',p.visited,!verified)+checkbox('pinned','Закрепить',p.pinned)+error+submit('Сохранить отметки')+'</form>'});
    attachForm(ctx,m,version,'PATCH',base+'/points/'+p.id+'/flags',form=>flagsBody(version,p,Object.fromEntries(['requiredPlace','visited','pinned'].map(k=>[k,form.elements.namedItem(k).checked]))),'Отметки сохранены');
}
function scheduleModal(ctx,day){
    const version=ctx.trip.version,base='/api/v1/trips/'+ctx.id;
    const m=modal({title:'Расписание дня '+day.dayNumber,wide:true,body:'<form class="space-y-3"><p class="text-sm">Измени необходимые интервалы или фиксацию. Сервер проверит часы работы, переезды, брони и расписание.</p>'+
        day.points.map(p=>'<fieldset data-slot="'+esc(p.id)+'" class="rounded-xl border p-3 space-y-2"'+(p.visited?' disabled':'')+'><legend>'+esc(p.name)+'</legend><div class="grid grid-cols-2 gap-2"><label>Начало'+localTime('start',p.startTime)+'</label><label>Конец'+localTime('end',p.endTime)+'</label></div>'+
            checkbox('fixed','Закрепить время',p.fixedTime)+'</fieldset>').join('')+checkbox('hours','Разрешаю изменение при неизвестных часах работы')+error+submit('Сохранить расписание')+'</form>'});
    attachForm(ctx,m,version,'PATCH',base+'/days/'+day.id+'/schedule',form=>scheduleBody(version,day,[...form.querySelectorAll('[data-slot]:not(:disabled)')].map(row=>({pointId:Number(row.dataset.slot),startTime:row.querySelector('[name="start"]').value,endTime:row.querySelector('[name="end"]').value,fixedTime:row.querySelector('[name="fixed"]').checked})),form.elements.namedItem('hours').checked),'Расписание обновлено');
}
function moveModal(ctx,p,from){
    if(!canMove(p))return;
    const version=ctx.trip.version,days=ctx.itinerary.days,base='/api/v1/trips/'+ctx.id;
    const m=modal({title:'Перенести или переставить: '+p.name,body:'<form class="space-y-3"><p class="text-sm">Укажи новый день, позицию и время. Изменятся только затронутые дни. Соседние посещения сохраняются; сервер проверяет интервалы и переезды.</p>'+
        '<label>День<select name="day" class="'+CLS.input+'">'+days.filter(d=>!d.restDay).map(d=>'<option value="'+esc(d.id)+'"'+(d.id===from.id?' selected':'')+'>День '+esc(d.dayNumber)+' · '+esc(d.date)+'</option>').join('')+'</select></label>'+
        '<label>Позиция в новом дне<select name="position" class="'+CLS.input+'"></select></label><p data-order class="text-xs text-slate-600"></p>'+
        '<div class="grid grid-cols-2 gap-2"><label>Начало'+localTime('start',p.startTime)+'</label><label>Конец'+localTime('end',p.endTime)+'</label></div>'+
        checkbox('hours','Разрешаю неизвестные часы')+error+submit('Подтвердить перенос')+'</form>'});
    const form=m.root.querySelector('form'),field=n=>form.elements.namedItem(n);
    const showPositions=()=>{const d=days.find(d=>d.id===Number(field('day').value));const points=d.points.filter(x=>x.id!==p.id);
        field('position').innerHTML=Array.from({length:points.length+1},(_,i)=>'<option value="'+(i+1)+'"'+(d.id===from.id&&i===from.points.indexOf(p)?' selected':'')+'>'+(i+1)+(points[i]?' перед '+esc(points[i].name):' в конце')+'</option>').join('');
        m.root.querySelector('[data-order]').textContent=points.map(x=>x.name+' '+(x.startTime||'?')+'–'+(x.endTime||'?')).join(' · ');
    };
    field('day').addEventListener('change',showPositions);showPositions();
    attachForm(ctx,m,version,'PUT',base+'/schedule/order',f=>moveBody(version,days,p.id,Number(field('day').value),Number(field('position').value),field('start').value,field('end').value,field('hours').checked),'Порядок обновлён');
}
export function openRestModal(ctx){
    if(!editingAvailable(ctx))return;
    const version=ctx.trip.version,dates=dateRange(ctx.trip.startDate,ctx.trip.endDate),old=ctx.trip.restDays||[];
    const m=modal({title:'Дни отдыха',body:'<form class="space-y-3"><p class="text-sm">День отдыха не заполняется посещениями. Если в выбранном дне уже есть места, их очистка требует отдельного согласия; защищённые посещения сервер сохранит, отказав в изменении.</p>'+
        dates.map(d=>'<label class="block"><input type="checkbox" name="date" value="'+esc(d)+'"'+checked(old.includes(d))+'> '+esc(d)+'</label>').join('')+
        checkbox('clear','Подтверждаю очистку только незащищённых посещений выбранных дней')+error+submit('Сохранить дни отдыха')+'</form>'});
    attachForm(ctx,m,version,'PUT','/api/v1/trips/'+ctx.id+'/rest-days',f=>restBody(version,[...f.querySelectorAll('[name="date"]:checked')].map(el=>el.value),dates,f.elements.namedItem('clear').checked),'Дни отдыха сохранены');
}
export function bindManualEditing(root,ctx){
    if(root.dataset.manualBound)return;
    root.dataset.manualBound='1';
    root.addEventListener('click',event=>{
        const el=event.target.closest('[data-manual]');
        if(!el||!editingAvailable(ctx))return;
        const id=Number(el.dataset.id),days=ctx.itinerary.days;
        const day=days.find(d=>d.id===id),from=days.find(d=>d.points.some(p=>p.id===id)),point=from?.points.find(p=>p.id===id);
        switch(el.dataset.manual){
            case 'add':if(day)openPlaceSearch(ctx,{dayId:id});break;
            case 'rest':openRestModal(ctx);break;
            case 'schedule':if(day)scheduleModal(ctx,day);break;
            case 'flags':if(point)flagsModal(ctx,point);break;
            case 'move':if(point)moveModal(ctx,point,from);break;
            case 'replace':if(point&&canReplace(point))openPlaceSearch(ctx,{pointId:id});break;
        }
    });
}
