import {CLS,esc,TRANSPORT_MODES,formatMoney} from '../ui.js';
import {get} from '../api.js';
import {mapRoute,projection} from './map-model.js';

let loader=null;
async function loadMapgl(){
    if(window.mapgl?.Map)return window.mapgl;
    if(loader)return loader;
    loader=new Promise((resolve,reject)=>{
        const script=document.createElement('script');
        // MapGL v1, not the legacy RasterJS loader. Key belongs in Map options.
        script.src='https://mapgl.2gis.com/api/js/v1';script.async=true;
        const timeout=setTimeout(()=>{script.remove();reject(Error('Карта не загрузилась'));},12000);
        script.onload=()=>{clearTimeout(timeout);window.mapgl?.Map?resolve(window.mapgl):reject(Error('MapGL недоступен'));};
        script.onerror=()=>{clearTimeout(timeout);script.remove();reject(Error('MapGL недоступен'));};
        document.head.appendChild(script);
    }).catch(e=>{loader=null;throw e;});
    return loader;
}
function icon(color,number){
    const svg='<svg xmlns="http://www.w3.org/2000/svg" width="32" height="32"><circle cx="16" cy="16" r="14" fill="'+color+'" stroke="white" stroke-width="2"/><text x="16" y="21" font-size="12" font-weight="bold" text-anchor="middle" fill="white">'+esc(number)+'</text></svg>';
    return 'data:image/svg+xml;charset=utf-8,'+encodeURIComponent(svg);
}
const button=(action,label)=>'<button type="button" class="'+CLS.btn+' '+CLS.ghost+' px-3 py-1 text-sm" data-map-act="'+action+'">'+esc(label)+'</button>';
export function createTripMap(root,trip){
    let days=[],selected='all',mode='local',map=null,objects=[],chosen=null,epoch=0,api=null,key=null,observer=null,fingerprint=null;
    const alive=()=>root.isConnected;
    const cleanObjects=()=>{for(const o of objects){try{o.destroy();}catch(_){}}objects=[];};
    function cleanMap(){cleanObjects();if(map){try{map.destroy();}catch(_){}map=null;}}
    function dispose(){epoch++;cleanMap();observer?.disconnect();observer=null;root.onclick=null;}
    if(typeof MutationObserver!=='undefined'){
        observer=new MutationObserver(()=>{if(!alive())dispose();});
        observer.observe(document.body,{childList:true,subtree:true});
    }
    function model(){return mapRoute(days,selected);}
    function detail(marker){
        chosen=marker?.key??null;
        const box=root.querySelector('[data-map-detail]');if(!box)return;
        if(!marker){box.textContent='Выбери посещение на схеме или в списке.';return;}
        const p=marker.point,price=p.visitPrice?.unit==='PER_GROUP'?' за группу':p.visitPrice?.unit==='PER_PERSON'?' на взрослого':' (единица неизвестна)';
        box.innerHTML='<strong>День '+esc(marker.dayNumber)+' · '+esc(marker.order)+'. '+esc(p.name)+'</strong><p>'+esc(p.startTime||'Время не указано')+(p.endTime?' – '+esc(p.endTime):'')+'</p>'+
            (p.address?'<p>'+esc(p.address)+'</p>':'')+'<p>'+esc(p.costEstimate==null?'Цена неизвестна':formatMoney(p.costEstimate)+price+(p.visitPrice?.quality==='APPROXIMATE'?' (оценка)':''))+'</p>'+
            '<p class="text-xs">'+(p.dgisId&&p.catalogVerifiedAt?'ID 2ГИС подтверждён':'Координаты/идентификатор не подтверждены каталогом')+'</p>'+
            (!marker.pos?'<p class="text-xs text-amber-700">Нет корректных координат</p>':'');
    }
    function schematic(m){
        const pr=projection(m.markers);
        if(!pr)return '<p class="rounded-xl bg-slate-50 p-4 text-sm">Нет посещений с координатами; список ниже остаётся доступен.</p>';
        const num=n=>Math.round(n*10)/10;
        return '<svg viewBox="0 0 640 320" role="img" aria-label="Схема координат посещений, не навигация" class="w-full rounded-xl bg-slate-50 border">'+
            m.legs.map(l=>{const [x1,y1]=pr.project(l.from.pos),[x2,y2]=pr.project(l.to.pos);return '<line x1="'+num(x1)+'" y1="'+num(y1)+'" x2="'+num(x2)+'" y2="'+num(y2)+'" stroke="'+l.color+'" stroke-width="2" stroke-dasharray="6 4"/>';}).join('')+
            m.markers.map(p=>{const [x,y]=pr.project(p.pos);return '<g data-map-point="'+esc(p.key)+'" role="button" tabindex="0" aria-label="'+esc(p.point.name)+'"><circle cx="'+num(x)+'" cy="'+num(y)+'" r="13" fill="'+p.color+'" stroke="white" stroke-width="2"/><text x="'+num(x)+'" y="'+num(y+4)+'" text-anchor="middle" fill="white" font-size="11">'+esc(p.order)+'</text></g>';}).join('')+'</svg>';
    }
    function render(message=''){
        if(!alive())return;
        const m=model();
        root.innerHTML='<section class="'+CLS.card+' p-4"><div class="flex flex-wrap items-center justify-between gap-2"><h2 class="text-lg font-bold">Карта и схема маршрута</h2>'+
            (mode==='provider'?button('local','Схема без подложки'):m.markers.length?button('provider','Открыть карту 2ГИС'):'')+'</div>'+
            '<p class="mt-2 text-sm text-slate-600">Нумерация по дням. Линии показывают только последовательность посещений, не дорогу, расстояние или навигацию.</p>'+
            (message?'<p role="status" class="mt-2 rounded-xl bg-amber-50 p-3 text-sm">'+esc(message)+'</p>':'')+
            '<div class="my-3 flex flex-wrap gap-2">'+button('day-all','Все дни')+days.map(d=>'<button type="button" data-map-day="'+esc(d.dayNumber)+'" aria-pressed="'+(String(selected)===String(d.dayNumber))+'" class="rounded-full border px-3 py-1 text-xs">День '+esc(d.dayNumber)+(d.restDay?' · отдых':'')+'</button>').join('')+'</div>'+
            (mode==='provider'?'<div data-map-canvas style="height:340px" class="rounded-xl overflow-hidden"></div>':schematic(m))+
            '<p class="mt-2 text-xs text-slate-500">На схеме '+m.markers.length+' · без координат '+m.missing.length+'</p>'+
            '<div class="mt-2 flex flex-wrap gap-2">'+[...m.markers,...m.missing].sort((a,b)=>a.dayNumber-b.dayNumber||a.order-b.order).map(p=>'<button type="button" data-map-point="'+esc(p.key)+'" class="rounded-lg border px-2 py-1 text-xs">'+esc(p.dayNumber+'.'+p.order+' '+p.point.name)+(p.pos?'':' (нет координат)')+'</button>').join('')+'</div>'+
            '<div data-map-detail class="mt-3 rounded-xl bg-slate-50 p-3 text-sm"></div></section>';
        detail([...m.markers,...m.missing].find(x=>x.key===chosen));
    }
    function drawProvider(){
        const m=model(),pr=projection(m.markers);if(!pr){mode='local';render();return;}
        const canvas=root.querySelector('[data-map-canvas]');if(!canvas)return;
        const zoom=Math.max(3,Math.min(16,Math.floor(Math.log2(360/Math.max(pr.span,0.01)))-1));
        map=new api.Map(canvas,{center:pr.center,zoom,key});
        if(typeof map.on==='function')for(const event of ['invalidtilekey','styleloaderror','webglcontextlost'])map.on(event,()=>fallback('Карта 2ГИС недоступна; сохранена схема.'));
        m.markers.forEach(p=>{
            const marker=new api.Marker(map,{coordinates:p.pos,icon:icon(p.color,p.order)});
            marker.on?.('click',()=>detail(p));objects.push(marker);
        });
        m.legs.forEach(l=>objects.push(new api.Polyline(map,{coordinates:[l.from.pos,l.to.pos],color:l.color,width:2})));
    }
    function fallback(message){epoch++;cleanMap();mode='local';render(message);}
    async function provider(){
        if(mode==='loading'||!model().markers.length)return;
        mode='loading';const token=++epoch;render('Загружается карта 2ГИС после явного выбора.');
        try{
            const config=await get('/api/v1/config',{auth:false,retry:false});
            if(!alive()||token!==epoch)return;
            key=config?.mapApiKey;
            if(!key){fallback('Ключ карты не настроен. Доступна схема без внешних запросов.');return;}
            api=await loadMapgl();
            if(!alive()||token!==epoch)return;
            mode='provider';render();drawProvider();
        }catch(e){if(alive()&&token===epoch)fallback('Карта недоступна. Схема сохранена.');}
    }
    function redraw(){
        cleanMap();render();
        if(mode==='provider'){try{drawProvider();}catch(_){fallback('Карта недоступна. Схема сохранена.');}}
    }
    root.onclick=e=>{
        const el=e.target.closest('[data-map-act],[data-map-day],[data-map-point]');if(!el)return;
        if(el.dataset.mapAct==='provider')provider();
        else if(el.dataset.mapAct==='local')fallback('');
        else if(el.dataset.mapAct==='day-all'||el.dataset.mapDay){selected=el.dataset.mapDay||'all';chosen=null;redraw();}
        else if(el.dataset.mapPoint){const m=model();detail([...m.markers,...m.missing].find(p=>p.key===el.dataset.mapPoint));}
    };
    root.addEventListener('keydown',e=>{if((e.key==='Enter'||e.key===' ')&&e.target.matches('g[data-map-point]')){e.preventDefault();const m=model();detail([...m.markers,...m.missing].find(p=>p.key===e.target.dataset.mapPoint));}});
    return {update(newDays){if(!alive())return;const next=JSON.stringify(newDays||[]);if(next===fingerprint)return;fingerprint=next;days=newDays||[];if(selected!=='all'&&!days.some(d=>String(d.dayNumber)===String(selected)))selected='all';if(mode==='loading'||mode==='provider'){fallback('Маршрут обновлён. Открой карту заново при необходимости.');return;}redraw();},destroy:dispose};
}
