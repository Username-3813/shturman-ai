import {useEffect,useLayoutEffect,useRef,useState,createContext,useContext,type ReactNode} from "react";
import {createPortal} from "react-dom";
import {ChevronLeft,ChevronRight,Pause,Play} from "lucide-react";
import art from "./city-art.json";
import "./city-scene.css";

import {cities,cityId,sceneArt} from "./city-data";
export {cities,cityId,sceneArt,cityCover} from "./city-data";
const CityContext=createContext<{city:string|null;choose:(city:string|null)=>void}>({city:null,choose:()=>{}});
export const VisualCityProvider=CityContext.Provider;
export const useVisualCity=()=>useContext(CityContext);
export function CityScene({city,className="",children}:{city?:string|null;className?:string;children:ReactNode}){
 const selection=useContext(CityContext).city;
 // An explicit unknown city must have a neutral backdrop, never another city's illustration.
 const requested=city===undefined?selection:city;
 return <Scene key={requested||"all"} city={requested} className={className}>{children}</Scene>;
}
function Scene({city,className,children}:{city:string|null;className:string;children:ReactNode}){
 const frames=sceneArt(city);const container=useRef<HTMLDivElement>(null);const [host,setHost]=useState<HTMLElement|null>(null);
 useLayoutEffect(()=>{setHost(container.current?.closest("main")||null);},[]);
 const [index,setIndex]=useState(0),[paused,setPaused]=useState(()=>typeof matchMedia!=="undefined"&&matchMedia("(prefers-reduced-motion: reduce)").matches);
 const [visible,setVisible]=useState(!document.hidden);
 const [previous,setPrevious]=useState<typeof art[number]|null>(null),[ready,setReady]=useState<string|null>(null);
 useEffect(()=>{const media=matchMedia("(prefers-reduced-motion: reduce)");const change=()=>{if(media.matches)setPaused(true);};const visibility=()=>setVisible(!document.hidden);media.addEventListener("change",change);document.addEventListener("visibilitychange",visibility);return()=>{media.removeEventListener("change",change);document.removeEventListener("visibilitychange",visibility);};},[]);
 const frame=frames[index%Math.max(1,frames.length)];
 const change=(delta:number)=>{if(!frame||frames.length<2)return;const next=(index+delta+frames.length)%frames.length;const shown=ready===frame.src?frame:previous;setPrevious(shown);setReady(shown?.src===frames[next].src?shown.src:null);setIndex(next);};
 useEffect(()=>{if(paused||!visible||frames.length<2)return;const timer=window.setTimeout(()=>change(1),8500);return()=>clearTimeout(timer);},[paused,visible,index,ready,frames.length]);
 const displayed=ready===frame?.src?frame:previous||frame;
 const name=displayed&&cities.find(c=>c.id===displayed.city)?.name;
 return <div ref={container} className={"city-scene "+className} data-city={cityId(city)||(!city?"all":"unknown")}>
 {host&&createPortal(<div aria-hidden="true" className={"city-backdrop "+(className==="home-hero"?"home-backdrop":"interior-backdrop")} data-city-backdrop={cityId(city)||(!city?"all":"unknown")}>
  {previous&&previous.src!==frame?.src&&<div className="scene-image scene-previous" key={previous.src}><picture><source media="(max-width: 700px)" srcSet={previous.small}/><img src={previous.src} alt="" decoding="async"/></picture></div>}
  {frame&&<div className={"scene-image scene-current "+(ready===frame.src?"ready":"")} key={frame.src}><picture><source media="(max-width: 700px)" srcSet={frame.small}/><img src={frame.src} alt="" decoding="async" fetchPriority="high" onLoad={()=>setReady(frame.src)}/></picture></div>}
  <div className="scene-shade" aria-hidden="true"/></div>,host)}
  <div className="scene-content">{children}</div>
  {displayed&&<div className="scene-toolbar"><div className="scene-place"><span>{name} · {displayed.description}</span><small>{frames.indexOf(displayed)+1}/{frames.length}</small></div>{frames.length>1&&<div className="scene-controls"><button type="button" aria-label="Предыдущая картина" onClick={()=>change(-1)}><ChevronLeft size={17}/></button><button type="button" aria-label={paused?"Возобновить смену картин":"Остановить смену картин"} onClick={()=>setPaused(v=>!v)}>{paused?<Play size={15}/>:<Pause size={15}/>}</button><button type="button" aria-label="Следующая картина" onClick={()=>change(1)}><ChevronRight size={17}/></button></div>}</div>}
 </div>;
}
export function Brand({size=38}:{size?:number}){return <span className="shturman-brand"><img src="/brand.svg" alt="" width={size} height={size}/><span className="brand-wordmark">Штурман <b>AI</b><small>ПУТЕШЕСТВУЙ С УМОМ</small></span></span>;}
