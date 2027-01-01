import {useRef,useState} from "react";
import {ArrowRight,ArrowLeft,SlidersHorizontal,Sun,Moon,Sparkles,PlayCircle,MapPin,ShieldCheck,Menu,X} from "lucide-react";
import {Brand,CityScene,cityCover,cities} from "./city-scene";
import {guideCities} from "./city-data";
import {composeHomePrompt,HOME_PROMPT_LIMIT} from "./home-prompt.ts";
import "./home-page.css";

const trips=[
 {id:"spb",city:"Санкт-Петербург",duration:"5 дней",note:"Семейное путешествие"},
 {id:"kazan",city:"Казань",duration:"3 дня",note:"История и культура"},
 {id:"sochi",city:"Сочи",duration:"7 дней",note:"Море и горы"},
 {id:"samara",city:"Самара",duration:"2 дня",note:"Бюджетные выходные"},
 {id:"moscow",city:"Москва",duration:"3 дня",note:"Поездка вдвоём"},
];
const moreNotes:Record<string,string>={nizhny:"Волга и история",kaliningrad:"Балтика и архитектура",ekaterinburg:"Уральская столица",vladivostok:"Море и мосты",yaroslavl:"Золотое кольцо"};
const popular=cities.map(c=>({ ...c,demo:trips.find(t=>t.id===c.id),note:trips.find(t=>t.id===c.id)?.note||moreNotes[c.id]}));
const PAGE_SIZE=5;
export function goDemo(id?:string){location.hash="#/demo"+(id?"/"+id:"");}
export default function Home({night,onTheme,onPlan,city,chooseCity}:{night:boolean;onTheme:()=>void;onPlan:(text:string,selectedCity?:string)=>void;city:string|null;chooseCity:(c:string|null)=>void}){
 const [offset,move]=useState(0),[query,edit]=useState(""),[settings,expand]=useState(false),[menu,setMenu]=useState(false),[error,setError]=useState("");
 const field=useRef<HTMLTextAreaElement>(null);
 return <main className={"home "+(night?"night":"")}><header className="home-header"><a className="logo" href="#/" aria-label="Штурман AI, главная" onClick={()=>chooseCity(null)}><Brand/></a>
  <nav className={"home-nav"+(menu?" is-open":"")} id="home-navigation" aria-label="Навигация" onKeyDown={e=>{if(e.key==="Escape")setMenu(false);}}><a href="#cities" onClick={()=>setMenu(false)}>Вдохновение</a><a href="#/routes" onClick={()=>setMenu(false)}>Маршруты</a><a href="/guides/" onClick={()=>setMenu(false)}>Путеводители</a></nav>
  <button className="home-menu" type="button" aria-label={menu?"Закрыть меню":"Открыть меню"} aria-controls="home-navigation" aria-expanded={menu} onClick={()=>setMenu(v=>!v)}>{menu?<X/>:<Menu/>}</button><button type="button" aria-label="Сменить тему" onClick={onTheme}>{night?<Sun/>:<Moon/>}</button><button className="mint" onClick={()=>{location.hash="#/login";}}>Войти</button></header>
  <CityScene className="home-hero" city={city}><div className="hero-eyebrow"><MapPin size={16}/> ОТКРЫВАЙ РОССИЮ С ИИ</div><h1>Твоё путешествие<br/>начинается здесь</h1>
  <form className="hero-form" onSubmit={e=>{e.preventDefault();const f=new FormData(e.currentTarget);try{const prompt=composeHomePrompt(query,settings,{days:String(f.get("days")||""),people:String(f.get("people")||""),budget:String(f.get("budget")||"")});setError("");onPlan(prompt);}catch(err){setError((err as Error).message);field.current?.focus();}}}>
   <label><Sparkles/><textarea ref={field} required maxLength={HOME_PROMPT_LIMIT} aria-label="Описание поездки" aria-describedby="home-prompt-count" value={query} onChange={e=>{edit(e.target.value);setError("");}} placeholder={city?"Планирую поездку: "+city+". 5 дней с семьёй. Любим историю, прогулки и местную кухню.":"Хочу поехать в Казань на 5 дней с семьёй. Любим историю, прогулки и местную кухню."}/></label>
   <div id="home-prompt-count" className="home-prompt-count">{query.length}/{HOME_PROMPT_LIMIT}</div>
   <div hidden={!settings} className="params" onChange={()=>setError("")}><label>Дней<input disabled={!settings} type="number" name="days" min="1" max="14" step="1"/></label><label>Человек<input disabled={!settings} type="number" name="people" min="1" max="6" step="1"/></label><label>Бюджет, ₽<input disabled={!settings} type="number" name="budget" min="0" max="9999999999.99" step="0.01"/></label></div>
   {error&&<p className="home-prompt-error" role="alert">{error}</p>}
   <footer><button type="button" aria-expanded={settings} onClick={()=>{expand(!settings);setError("");}}><SlidersHorizontal/> Параметры поездки</button><button className="primary" type="submit">Спланировать путешествие <ArrowRight/></button></footer>
  </form><button className="demo" onClick={()=>goDemo(trips.find(c=>c.city===city)?.id)}><PlayCircle/> Попробовать без регистрации</button><button type="button" className="manual-prepare" onClick={()=>onPlan("")}>Заполнить параметры самостоятельно <ArrowRight size={16}/></button><div className="hero-trust"><ShieldCheck size={16}/> Бесплатный демо-режим <span>·</span> 5 готовых путешествий</div>
  </CityScene>
  <article id="cities"><footer><div><div className="home-kicker">ВДОХНОВЕНИЕ</div><h2>Популярные направления</h2></div><span className="popular-count" aria-live="polite">{offset+1}–{Math.min(offset+PAGE_SIZE,popular.length)} из {popular.length}</span><button aria-label="Предыдущие города" onClick={()=>move((offset-PAGE_SIZE+popular.length)%popular.length)}><ArrowLeft/></button><button aria-label="Следующие города" onClick={()=>move((offset+PAGE_SIZE)%popular.length)}><ArrowRight/></button></footer>
   <div className="grid popular-grid">{popular.slice(offset,offset+PAGE_SIZE).map(t=><button key={t.id} className="card" onClick={()=>{chooseCity(t.name);if(t.demo){goDemo(t.demo.id);}else{onPlan("Хочу поехать в "+t.name,t.name);}}} aria-label={t.name+" — "+(t.demo?"открыть демо":"спланировать поездку")}><img src={cityCover(t.id)} alt="" loading="lazy"/><span><small>{t.note}</small>{t.name}<small>{t.demo?t.demo.duration+" · демо":"Спланировать поездку"}</small></span></button>)}</div>
   <p className="photo-caption">Художественные виды городов. Пять готовых демонстрационных маршрутов; остальные направления доступны для планирования.</p>
  </article>
  <article id="guides"><footer><div><div className="home-kicker">ПУТЕВОДИТЕЛИ</div><h2>Куда сходить и что посмотреть</h2></div><a href="/guides/">Все статьи <ArrowRight size={17}/></a></footer><div className="guide-links">{guideCities.map(c=><a key={c.id} href={"/guides/"+c.id+"/"}><img src={cityCover(c.id)} alt="" loading="lazy"/><span>Путеводитель: {c.name}<br/><small>Идеи для самостоятельного маршрута</small></span></a>)}</div></article>
  <div className="home-footer"><Brand size={30}/><span>Локальный предпросмотр нового интерфейса</span></div>
 </main>;
}
