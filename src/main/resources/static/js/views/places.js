import {api,get} from '../api.js';
import {CLS,esc,modal,setBusy,showFormError,toast} from '../ui.js';
import {addPlaceBody,replacePlaceBody} from './manual-editing.js';

export function editingAvailable(ctx){return !!ctx.editable&&!ctx.editBusy&&!ctx.hoursBusy&&(!ctx.generation||ctx.generation.canStart)&&!!ctx.el?.gen?.isConnected;}
export async function saveManual(ctx,method,path,body,m,form,button,success='Изменения сохранены'){
    if(!editingAvailable(ctx)||!m.el.isConnected)return;
    if(body?.expectedRouteVersion!=null&&body.expectedRouteVersion!==ctx.trip.version){
        showFormError(form,'Маршрут изменился. Открой форму заново.');return;
    }
    ctx.editBusy=true;setBusy(button,true,'Сохраняем...');
    try{
        const result=await api(method,path,body,{retry:false});
        m.close();
        toast(success,'success');
        if(result?.warnings?.length)toast(result.warnings.join('; '),'info');
        if(ctx.el.gen.isConnected){try{await ctx.refresh();}catch(_){ctx.editable=false;ctx.renderAll();toast('Изменения сохранены. Обнови страницу для актуальных данных','info');}}
    }catch(error){
        const message=error.message||'Запрос не выполнен';
        if(error.status===400||error.status===422){
            if(m.el.isConnected)showFormError(form,message);else toast(message,'error');
        }else{
            m.close();toast(message+'. Автоматический повтор не выполнялся.','error');
            if(ctx.el.gen.isConnected){
                try{await ctx.refresh();}catch(_){ctx.editable=false;ctx.renderAll();toast('Обнови страницу перед следующей правкой','error');}
            }
        }
    }finally{ctx.editBusy=false;setBusy(button,false);}
}
export function openPlaceSearch(ctx,selection={}){
    if(!editingAvailable(ctx))return;
    const days=ctx.itinerary.days.filter(d=>!d.restDay),version=ctx.trip.version;
    const target=selection.pointId?days.flatMap(d=>d.points).find(p=>p.id===selection.pointId):null;
    if(!days.length||selection.pointId&&!target){toast('Нет доступного дня или посещения','error');return;}
    const dayChoices=days.map(d=>'<option value="'+esc(d.id)+'"'+(d.id===selection.dayId?' selected':'')+'>День '+esc(d.dayNumber)+' · '+esc(d.date)+'</option>').join('');
    const m=modal({title:target?'Заменить «'+target.name+'»':'Добавить место 2ГИС',wide:true,body:
        '<form data-search class="flex gap-2"><input name="q" class="'+CLS.input+'" minlength="2" maxlength="120" required placeholder="Музей, парк, кафе"><button type="submit" class="'+CLS.btn+' '+CLS.primary+'">Найти</button></form>'+
        '<p class="mt-2 text-sm text-slate-600">Поиск только по явному запросу через 2ГИС; используется лимит поиска. Подтверждение места выполняет сервер.</p>'+
        (target?'<p class="mt-2 text-sm">Сохраняется интервал: '+esc(target.startTime)+'–'+esc(target.endTime)+'. Сервер проверит возможность замены.</p>':'')+
        '<div data-results class="mt-3 space-y-3"></div>'});
    const results=m.root.querySelector('[data-results]'),search=m.root.querySelector('[data-search]');
    let searching=false;
    const label=(title,html)=>'<label class="block text-sm">'+title+html+'</label>';
    const card=p=>'<form class="rounded-xl border p-3 space-y-2" data-place-id="'+esc(p.id)+'"><h3 class="font-semibold">'+esc(p.name)+'</h3>'+
        '<p class="text-sm text-slate-600">'+esc(p.address||'Адрес не указан')+(p.rating==null?' · рейтинг неизвестен':' · рейтинг '+esc(p.rating))+'</p>'+
        (target?'':label('День','<select name="day" class="'+CLS.input+'">'+dayChoices+'</select>')+
            '<div class="grid grid-cols-2 gap-2">'+label('Начало','<input name="start" type="time" required class="'+CLS.input+'">')+
            label('Конец','<input name="end" type="time" required class="'+CLS.input+'">')+'</div>'+
            '<label class="block text-sm"><input name="hours" type="checkbox"> Разрешаю неизвестные часы работы</label>')+
        '<label class="block text-sm"><input name="revisit" type="checkbox"> Разрешаю повторное посещение</label>'+
        '<p data-form-error class="hidden rounded-xl bg-rose-50 p-2 text-sm text-rose-700"></p><button type="submit" class="'+CLS.btn+' '+CLS.primary+'">'+(target?'Подтвердить замену':'Подтвердить добавление')+'</button></form>';
    search.addEventListener('submit',async e=>{
        e.preventDefault();if(searching||!editingAvailable(ctx)||!m.el.isConnected||!search.reportValidity())return;
        if(ctx.trip.version!==version){toast('Маршрут изменился. Открой поиск заново','error');m.close();return;}
        const q=search.elements.namedItem('q').value.trim();if(q.length<2)return;
        searching=true;const button=search.querySelector('button');setBusy(button,true,'Ищем...');
        try{
            const places=await get('/api/v1/trips/'+ctx.id+'/places?q='+encodeURIComponent(q),{retry:false});
            if(!m.el.isConnected)return;
            results.innerHTML=Array.isArray(places)&&places.length?places.filter(p=>p.id).map(card).join(''):'<p class="text-sm text-slate-500">Ничего не найдено</p>';
        }catch(error){if(m.el.isConnected)results.textContent=error.message;}
        finally{searching=false;setBusy(button,false);}
    });
    results.addEventListener('submit',async e=>{
        e.preventDefault();const form=e.target;if(!editingAvailable(ctx)||!m.el.isConnected||!form.reportValidity())return;
        const field=n=>form.elements.namedItem(n);
        try{
            const body=target?replacePlaceBody(version,form.dataset.placeId,field('revisit').checked):
                addPlaceBody(version,form.dataset.placeId,field('start').value,field('end').value,field('hours').checked,field('revisit').checked);
            await saveManual(ctx,target?'PATCH':'POST',target?'/api/v1/trips/'+ctx.id+'/points/'+target.id+'/place':
                '/api/v1/trips/'+ctx.id+'/days/'+encodeURIComponent(field('day').value)+'/places',body,m,form,form.querySelector('button[type="submit"]'),target?'Место заменено':'Место добавлено');
        }catch(error){showFormError(form,error.message);}
    });
}
