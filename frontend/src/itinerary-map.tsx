import {useEffect,useRef,useState,useMemo,useId} from "react";
import {MapPin,Plus,Minus,LocateFixed,Layers,AlertCircle} from "lucide-react";
import {sceneArt} from "./city-scene";
import {mapModel,fit,type Day,type Marker} from "./itinerary-model.ts";
import {mapConfig} from "./itinerary-api";
let loader:Promise<any>|null=null;
function loadMapgl():Promise<any>{
 const w=window as unknown as {mapgl?:any};if(w.mapgl?.Map)return Promise.resolve(w.mapgl);
 if(loader)return loader;
 loader=new Promise((resolve,reject)=>{const script=document.createElement("script");script.src="https://mapgl.2gis.com/api/js/v1";script.async=true;const timer=window.setTimeout(()=>{script.remove();reject(Error("Карта не загрузилась."))},12000);script.onload=()=>{clearTimeout(timer);w.mapgl?.Map?resolve(w.mapgl):reject(Error("MapGL недоступен."))};script.onerror=()=>{clearTimeout(timer);script.remove();reject(Error("MapGL недоступен."))};document.head.appendChild(script)}).catch(e=>{loader=null;throw e});return loader;
}
function icon(number:number){return "data:image/svg+xml;charset=utf-8,"+encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="36" height="36"><circle cx="18" cy="18" r="16" fill="#19dcc6" stroke="#071426" stroke-width="2"/><text x="18" y="23" text-anchor="middle" font-size="16" font-weight="bold" fill="#071426">'+number+'</text></svg>')}
export default function ItineraryMap({days,city,selected,focus,onFocus}:{days:Day[];city:string;selected:number;focus:number|null;onFocus:(marker:Marker)=>void}){
 const [all,setAll]=useState(false),[zoom,setZoom]=useState(1),[mode,setMode]=useState<"local"|"loading"|"provider">("local"),[message,setMessage]=useState("");
 const canvas=useRef<HTMLDivElement>(null),provider=useRef<{map:any;objects:any[]}|null>(null),epoch=useRef(0);const prefix=useId().replaceAll(":","")+"route";
 const model=useMemo(()=>mapModel(days,all?"all":selected),[days,selected,all]);const pr=fit(model.markers);const art=sceneArt(city)[0];const fingerprint=JSON.stringify([model.markers.map(m=>[m.point.id,m.position,m.day.dayNumber]),model.links.map(l=>[l.from.point.id,l.to.point.id])]);
 function dispose(){const p=provider.current;if(p){p.objects.forEach(o=>{try{o.destroy()}catch{}});try{p.map.destroy()}catch{}provider.current=null}}
 function close(note=""){epoch.current++;dispose();setMode("local");setMessage(note)}
 useEffect(()=>{setZoom(1);close();return()=>{epoch.current++;dispose()}},[fingerprint]);
 async function open(){
  if(mode!=="local"||!pr)return;let e=++epoch.current;setMode("loading");setMessage("");
  try{const key=await mapConfig();if(e!==epoch.current)return;if(!key){close("Ключ карты 2ГИС не настроен. Схема работает без внешних запросов.");return}
   const api=await loadMapgl();if(e!==epoch.current||!canvas.current)return;
   const map=new api.Map(canvas.current,{center:pr.center,zoom:Math.max(3,Math.min(16,Math.floor(Math.log2(360/Math.max(pr.span,.01)))-1)),key});const objects:any[]=[];provider.current={map,objects};setMode("provider");
   for(const event of ["invalidtilekey","styleloaderror","webglcontextlost"])map.on?.(event,()=>{if(e===epoch.current)close("Карта 2ГИС недоступна. Схема сохранена.")});
   model.markers.forEach(m=>{const marker=new api.Marker(map,{coordinates:m.position,icon:icon(m.number)});marker.on?.("click",()=>onFocus(m));objects.push(marker)});model.links.forEach(l=>objects.push(new api.Polyline(map,{coordinates:[l.from.position,l.to.position],width:3,color:"#14b8a6"})));
  }catch{if(e===epoch.current)close("Карта 2ГИС недоступна. Схема сохранена.")}
 }
 const selectedMarker=model.markers.find(m=>m.point.id===focus);const coords=selectedMarker&&pr?pr.project(selectedMarker.position):[425,280];const w=850/zoom,h=560/zoom,cx=Math.max(w/2,Math.min(850-w/2,coords[0])),cy=Math.max(h/2,Math.min(560-h/2,coords[1]));
 return <div className="real-map">
 <div className="real-map-heading"><div><MapPin size={19}/><strong>{city}</strong><small>{all?"Все дни":"День "+selected} · {mode==="provider"?"2ГИС":"схема координат"}</small></div><div className="real-map-options"><button type="button" className="real-map-toggle" aria-pressed={all} onClick={()=>setAll(v=>!v)}>{all?"Только день":"Все дни"}</button>{mode!=="local"?<button type="button" className="real-map-toggle" onClick={()=>close()}>Схема</button>:<button type="button" className="real-map-toggle" onClick={open} disabled={!pr}><Layers size={15}/> Карта 2ГИС</button>}</div></div>
 {message&&<div className="real-map-notice" role="status"><AlertCircle size={16}/>{message}</div>}
 <div className="real-map-canvas" style={art?{backgroundImage:"linear-gradient(125deg,#071426d8,#0b3347c9),url("+art.src+")"}:undefined}>
 <div ref={canvas} className={"provider-map "+(mode!=="local"?"shown":"")} aria-label="Интерактивная карта 2ГИС"/>
 {mode==="loading"&&<div className="map-loading" role="status">Загружаем карту после твоего выбора…</div>}
 {mode==="local"&&<><svg viewBox={(cx-w/2)+" "+(cy-h/2)+" "+w+" "+h} preserveAspectRatio="xMidYMid meet" role="group" aria-label="Схема по координатам маршрута. Иллюстрация на фоне, не навигация.">
 <defs><pattern id={prefix+"grid"} width="42" height="42" patternUnits="userSpaceOnUse"><path d="M42 0H0V42" stroke="#85c2dc" strokeOpacity=".12" fill="none"/></pattern><filter id={prefix+"glow"} x="-40%" y="-50%" width="180%" height="200%"><feGaussianBlur stdDeviation="3"/></filter></defs>
 <rect width="850" height="560" fill={"url(#"+prefix+"grid)"}/>
 {pr&&model.links.map((link,i)=>{const [x1,y1]=pr.project(link.from.position),[x2,y2]=pr.project(link.to.position);return <g key={i}><line x1={x1} y1={y1} x2={x2} y2={y2} stroke="#00d9ca" strokeWidth="13" opacity=".33" filter={"url(#"+prefix+"glow)"}/><line x1={x1} y1={y1} x2={x2} y2={y2} stroke="#092c39" strokeWidth="10" strokeLinecap="round"/><line x1={x1} y1={y1} x2={x2} y2={y2} stroke="#18dfca" strokeWidth="5" strokeDasharray="9 7" strokeLinecap="round"/></g>})}
 {pr&&model.markers.map(m=>{const [x,y]=pr.project(m.position),active=m.point.id===focus;const name=m.point.name.length>26?m.point.name.slice(0,24)+"…":m.point.name;const labelWidth=Math.max(70,name.length*7+18),left=x>500;return <g key={m.point.id} transform={"translate("+x+" "+y+")"} role="button" tabIndex={0} aria-label={m.point.name+" на схеме"} aria-pressed={active} onClick={()=>onFocus(m)} onKeyDown={e=>{if(e.key==="Enter"||e.key===" "){e.preventDefault();onFocus(m)}}} className="real-map-marker"><rect aria-hidden="true" x={(!all||active)&&left?-labelWidth-12:-25} y="-64" width={(!all||active)?labelWidth+37:50} height="77" fill="transparent" pointerEvents="all"/><path d="M0 -3C-6 -13 -24 -20 -24 -39A24 24 0 0 1 24 -39C24 -20 6 -13 0 -3Z" fill={active?"#fff":"#24dfc9"} stroke="#071426" strokeWidth="2.5"/><text y="-30" textAnchor="middle" fill="#062c35" fontSize="18" fontWeight="850">{all?m.day.dayNumber+"."+m.number:m.number}</text><circle r="5" fill="#fff" stroke="#071426" strokeWidth="2"/>{(!all||active)&&<g><rect x={left?-labelWidth-12:12} y="-12" width={labelWidth} height="26" rx="8" fill="#071426ec" stroke={active?"#6bf7e5":"#567889"}/><text x={left?-labelWidth-4:20} y="5" fill="#fff" fontSize="13" fontWeight="700">{name}</text></g>}<title>{m.point.name}</title></g>})}
 {!pr&&<text x="425" y="280" textAnchor="middle" fontSize="21" fontWeight="700" fill="#fff">Нет точек с координатами</text>}
 </svg><div className="real-map-controls"><button type="button" aria-label="Приблизить схему" disabled={zoom>=1.8} onClick={()=>setZoom(z=>Math.min(1.8,Math.round((z+.2)*10)/10))}><Plus size={22}/></button><button type="button" aria-label="Отдалить схему" disabled={zoom<=1} onClick={()=>setZoom(z=>Math.max(1,Math.round((z-.2)*10)/10))}><Minus size={22}/></button><button type="button" aria-label="Вписать маршрут" onClick={()=>setZoom(1)}><LocateFixed size={20}/></button></div><div className="real-map-legend">Схема координат · фон — иллюстрация города<br/>Линии — порядок посещений, не дорога и не навигация.</div></>}
 </div><div className="real-map-footer"><span>{model.markers.length} с координатами · {model.missing.length} без координат</span>{selectedMarker&&<strong>{selectedMarker.point.name}</strong>}</div>
 </div>
}
