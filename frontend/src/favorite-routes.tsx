import {useEffect,useRef,useState} from "react";
import {ArrowLeft,ArrowRight,Heart,AlertCircle,RotateCcw,Sun,Moon,Menu,X,Compass} from "lucide-react";
import {Brand,CityScene,useVisualCity} from "./city-scene";
import {RouteCard} from "./public-route-catalog";
import AccountNavigation from "./account-navigation";
import {type Page} from "./public-routes-api";
import {favoritePageSizes,favoriteLoginPath,previousIfEmpty} from "./favorite-routes-model.ts";
import {restoreSession,listFavorites,removeFavorite,favoriteError} from "./favorite-routes-api";
import "./public-route-catalog.css";
import "./favorite-routes.css";
const fixture=import.meta.env.VITE_SHTURMAN_CATALOG_FIXTURE==="1";
type State={status:"checking"|"guest"|"loading"|"ready"|"error";data?:Page;error?:ReturnType<typeof favoriteError>};
export default function FavoriteRoutes({night,onTheme}:{night:boolean;onTheme:()=>void}){
 const {choose}=useVisualCity(),[menu,setMenu]=useState(false),[logged,setLogged]=useState(false),[page,setPage]=useState(0),[size,setSize]=useState(6),[revision,reload]=useState(0),[state,setState]=useState<State>({status:"checking"}),[busy,setBusy]=useState<string|null>(null),[note,setNote]=useState(""),[actionError,setActionError]=useState("");
 const epoch=useRef(0),mutation=useRef(false),results=useRef<HTMLElement>(null);
 useEffect(()=>{
  let live=true;const e=epoch.current;
  restoreSession().then(ok=>{if(live&&e===epoch.current){setLogged(ok);setState({status:ok?"loading":"guest"})}});
  const clear=()=>{epoch.current++;setLogged(false);setState({status:"guest"});setPage(0);setNote("");setActionError("");setBusy(null);};
  window.addEventListener("session-expired",clear);window.addEventListener("session-changed",clear);
  return()=>{live=false;epoch.current++;window.removeEventListener("session-expired",clear);window.removeEventListener("session-changed",clear)};
 },[]);
 useEffect(()=>{
  if(!logged)return;
  let live=true;const e=epoch.current;setState({status:"loading"});
  listFavorites(page,size).then(data=>{
   if(!live||e!==epoch.current)return;
   const previous=previousIfEmpty(data);if(previous!==page){setPage(previous);return;}
   setState({status:"ready",data});
  }).catch(error=>{if(live&&e===epoch.current){const info=favoriteError(error);if(info.auth){setLogged(false);setState({status:"guest"})}else setState({status:"error",error:info});}});
  return()=>{live=false};
 },[logged,page,size,revision]);
 async function remove(id:string){
  if(!logged||mutation.current||state.status!=="ready"||!state.data?.content.some(c=>c.id===id))return;
  mutation.current=true;setBusy(id);setNote("");setActionError("");const e=epoch.current;
  try{await removeFavorite(id);if(e===epoch.current)setNote("Маршрут удалён из избранного.")}
  catch(error){if(e===epoch.current){const info=favoriteError(error);setActionError("Не удалось подтвердить удаление. "+info.message+" Список будет обновлён.")}}
  finally{mutation.current=false;if(e===epoch.current){setBusy(null);reload(r=>r+1)}}
 }
 function move(next:number){if(busy||next<0||next>1000)return;setNote("");setActionError("");setPage(next);results.current?.scrollIntoView({block:"start",behavior:"auto"});}
 const data=state.data;
 return <main className={"home route-catalog favorite-routes "+(night?"night":"")}><header className="home-header"><a className="logo" href="#/" aria-label="Штурман AI, главная" onClick={()=>choose(null)}><Brand/></a><nav className={"home-nav"+(menu?" is-open":"")} id="favorite-navigation" aria-label="Навигация" onKeyDown={e=>{if(e.key==="Escape")setMenu(false)}}><a href="/#cities">Вдохновение</a><a href="#/routes">Маршруты</a><a href="#/favorites" aria-current="page">Избранное</a><a href="/guides/">Путеводители</a>{logged&&<a href="#/profile">Личный кабинет</a>}</nav><button className="home-menu" type="button" aria-label={menu?"Закрыть меню":"Открыть меню"} aria-controls="favorite-navigation" aria-expanded={menu} onClick={()=>setMenu(v=>!v)}>{menu?<X/>:<Menu/>}</button><button type="button" aria-label="Сменить тему" onClick={onTheme}>{night?<Sun/>:<Moon/>}</button><a className="mint" href={logged?"#/trips":favoriteLoginPath}>{logged?"Мои поездки":"Войти"}</a></header>
 <CityScene className="home-hero"><div className="hero-eyebrow"><Heart size={16}/> СОХРАНЁННЫЕ ПУТЕШЕСТВИЯ</div><h1>Избранное</h1><p>Маршруты, к которым хочется вернуться.</p><a className="favorite-browse" href="#/routes"><Compass size={18}/> Найти новые маршруты <ArrowRight size={17}/></a>{fixture&&<div className="route-fixture" role="note">Локальная проверка · учебные публикации</div>}</CityScene>
 <article ref={results} className="published-results">{logged&&<AccountNavigation current="favorites" disabled={!!busy}/>}<header className="published-results-head"><div><div className="home-kicker">ЛИЧНАЯ КОЛЛЕКЦИЯ</div><h2>Сохранённые маршруты</h2></div>{logged&&<label className="favorite-size">На странице<select aria-label="Маршрутов на странице" value={size} disabled={!!busy} onChange={e=>{setPage(0);setSize(Number(e.target.value));setNote("");setActionError("")}}>{favoritePageSizes.map(n=><option key={n} value={n}>{n}</option>)}</select></label>}</header>
 {note&&<p className="favorite-note" role="status">{note}</p>}{actionError&&<p className="published-error" role="alert">{actionError}</p>}
 {(state.status==="checking"||state.status==="loading")&&<div className="published-state" role="status">{state.status==="checking"?"Проверяем сессию…":"Загружаем избранное…"}</div>}
 {state.status==="guest"&&<div className="published-state"><Heart size={36}/><h3>Твоё избранное ждёт тебя</h3><p>Войди, чтобы увидеть сохранённые маршруты. Личный список не показывается без авторизации.</p><a className="primary" href={favoriteLoginPath}>Войти <ArrowRight size={17}/></a><a className="favorite-secondary" href="#/routes">Посмотреть каталог</a></div>}
 {state.status==="error"&&state.error&&<div className="published-state" role="alert"><AlertCircle size={34}/><h3>{state.error.title}</h3><p>{state.error.message}</p><button className="primary" type="button" onClick={()=>reload(v=>v+1)}><RotateCcw size={17}/> Повторить</button></div>}
 {state.status==="ready"&&data&&<><div className="published-result-count" aria-live="polite">Страница {data.page+1} · маршрутов: {data.content.length}</div>{data.content.length?<div className="published-grid">{data.content.map(card=><RouteCard key={card.id} card={card} onOpen={()=>choose(card.city)} action={<button type="button" className="favorite-remove" aria-label={"Убрать из избранного: "+card.title} disabled={!!busy} onClick={()=>remove(card.id)}><Heart size={17} fill="currentColor"/>{busy===card.id?"Удаляем…":"Убрать"}</button>}/>)}</div>:<div className="published-state"><Heart size={36}/><h3>Пока нет сохранённых маршрутов</h3><p>Открой интересный опубликованный маршрут и добавь его в избранное.</p><a className="primary" href="#/routes">В каталог <ArrowRight size={17}/></a></div>}{(data.page>0||data.hasNext)&&<div className="published-pagination"><button type="button" onClick={()=>move(data.page-1)} disabled={data.page===0||!!busy}><ArrowLeft size={17}/> Назад</button><span>Страница {data.page+1}</span><button type="button" onClick={()=>move(data.page+1)} disabled={!data.hasNext||data.page>=1000||!!busy}>Далее <ArrowRight size={17}/></button></div>}</>}
 </article><div className="home-footer"><Brand size={30}/><span>Локальный предпросмотр нового интерфейса</span></div></main>;
}
