import {useEffect,useRef,useState} from "react";
import {Activity,CalendarClock,ChartNoAxesColumn,ShieldCheck,Compass,Map,MessageCircle,Users,Search,Backpack,CloudSun,FileDown,Globe,FileCheck,Flag,UserRound,ArrowRight,Sun,Moon,Menu,X,LogOut,AlertCircle,RotateCcw} from "lucide-react";
import {Brand,CityScene,useVisualCity} from "./city-scene";
import AccountNavigation from "./account-navigation";
import {russianAI,meter,reserveInfo,quotaSummary,quotaWarning,utcTime,localTime,type MyLimits,type Quota,type GenerationState} from "./limits-model.ts";
import {restoreSession,readLimits,limitsError} from "./limits-api";
import {logout} from "./profile-api";
import "./public-route-catalog.css";
import "./profile-page.css";
import "./limits-page.css";
const fixture=import.meta.env.VITE_SHTURMAN_CATALOG_FIXTURE==="1";
const loginPath="#/login?returnTo=%2Flimits";
const icons:Record<string,typeof Compass>={FULL_GENERATION:Compass,PARTIAL_REBUILD:Map,AI_CHAT:MessageCircle,GROUP_CHAT:Users,PLACE_SEARCH:Search,PACKING:Backpack,WEATHER_ADVICE:CloudSun,PDF_EXPORT:FileDown,PUBLICATION:Globe,PUBLICATION_SUBMISSION:FileCheck,PUBLICATION_REPORT:Flag};
function Meter({label,used,limit,remaining}:{label:string;used:number;limit:number;remaining:number}){
 const m=meter(used,limit,remaining);
 return <div className={"limits-meter "+m.tone}><div className="limits-meter-title"><strong>{label}</strong><span>Осталось <b>{remaining}</b> из {limit}</span></div><div className="limits-track" role="progressbar" aria-label={label} aria-valuemin={0} aria-valuemax={Math.max(1,limit)} aria-valuenow={Math.min(used,limit)} aria-valuetext={used+" из "+limit+" использовано"}><span style={{width:(m.percent??0)+"%"}}/></div><div className="limits-meter-caption"><span>Использовано {used} из {limit}</span>{m.tone==="exhausted"?<strong>Исчерпан</strong>:m.tone==="warning"?<strong>Близко к лимиту</strong>:<span>{m.percent??0}%</span>}</div></div>;
}
function Generation({data:g}:{data:GenerationState}){
 return <section className="profile-panel limits-generation"><h3><Compass size={23}/> Полная генерация: попытки и результаты</h3><p>Попытки запуска и места для результатов считаются раздельно. Зарезервированное место занято до завершения или освобождения сервером.</p><div className="limits-generation-meters"><Meter label="Попытки за сутки" used={g.attemptsUsed} limit={g.attemptsLimit} remaining={Math.max(0,g.attemptsLimit-g.attemptsUsed)}/><Meter label="Занятые места результатов за сутки" used={g.occupiedResultSlots} limit={g.resultLimit} remaining={Math.max(0,g.resultLimit-g.occupiedResultSlots)}/></div><div className="limits-stat-grid"><div><strong>{g.resultsApplied}</strong><span>Результаты применены</span></div><div><strong>{g.activeReservations}</strong><span>Активные резервации</span></div><div><strong>{g.legacyOccupiedSlots}</strong><span>Другие ранее занятые места</span></div></div><p>Резерв путешественника не применяется к полной генерации.</p></section>
}
function QuotaCard({q,active}:{q:Quota;active:boolean}){
 const Icon=icons[q.type]??Activity;const reserve=reserveInfo(q,active);
 const hasDay=q.limitDay>0||q.type!=="PUBLICATION";
 return <section className="profile-panel limits-quota" data-quota={q.type}><h3><Icon size={20}/>{russianAI(q.label)}</h3><p className="limits-summary">{quotaSummary(q,active)}</p>
 {hasDay&&<Meter label="За сутки" used={q.usedDay} limit={q.limitDay} remaining={q.remainingDay}/>}
 {q.limitMonth!==null&&<Meter label="За месяц" used={q.usedMonth!} limit={q.limitMonth} remaining={q.remainingMonth!}/>}
 {reserve&&<div className={"limits-reserve-mini "+(reserve.available?"active":"")}><ShieldCheck size={17}/><div><strong>Остаток резерва: {reserve.remaining}</strong><small>{reserve.text}</small></div></div>}
 {q.warnings.length>0&&<ul className="limits-warnings" aria-label="Предупреждения сервера">{q.warnings.map((w,i)=><li key={i}><AlertCircle size={16}/><span>{quotaWarning(q,w,active)}</span></li>)}</ul>}
 {q.type==="GROUP_CHAT"&&<p className="limits-scope-note">Значения из личной сводки. Общий остаток конкретной группы проверяется сервером в поездке.</p>}
 {q.type==="PLACE_SEARCH"&&<p className="limits-scope-note">Минутные ограничения не входят в этот ответ сервера.</p>}
 <div className="limits-reset"><CalendarClock size={15}/><span>Сброс {q.type==="PUBLICATION"?"месячной":"суточной"} квоты: {utcTime(q.resetAtUtc)}</span></div></section>;
}
type State="checking"|"guest"|"ready"|"error";
export default function LimitsPage({night,onTheme}:{night:boolean;onTheme:()=>void}){
 const {choose}=useVisualCity();const [menu,setMenu]=useState(false),[state,setState]=useState<State>("checking"),[data,setData]=useState<MyLimits|null>(null),[error,setError]=useState(""),[note,setNote]=useState(""),[reloadCount,reload]=useState(0),[busy,setBusy]=useState(false),[updatedAt,setUpdatedAt]=useState<number|null>(null);
 const epoch=useRef(0),lock=useRef(false);
 useEffect(()=>{const e=++epoch.current;let live=true;setData(null);setError("");setNote("");setUpdatedAt(null);setState("checking");
  const clear=()=>{epoch.current++;setData(null);setUpdatedAt(null);setError("");setState("guest");setNote("Сессия изменена. Войди снова.")};
  window.addEventListener("session-expired",clear);window.addEventListener("session-changed",clear);
  (async()=>{try{if(!await restoreSession()){if(live&&e===epoch.current)setState("guest");return}const result=await readLimits();if(live&&e===epoch.current){setData(result);setUpdatedAt(Date.now());setState("ready")}}catch(err){if(live&&e===epoch.current){const info=limitsError(err);setError(info.message);setState(info.status===401?"guest":"error")}}})();
  return()=>{live=false;epoch.current++;window.removeEventListener("session-expired",clear);window.removeEventListener("session-changed",clear)};
 },[reloadCount]);
 async function exit(){if(lock.current)return;lock.current=true;setBusy(true);setError("");const e=epoch.current;try{await logout();if(e===epoch.current){setData(null);setUpdatedAt(null);setState("guest");setNote("Ты вышел из аккаунта.")}}catch(err){if(e===epoch.current)setError(limitsError(err).message)}finally{lock.current=false;setBusy(false)}}
 const warningCount=data?.quotas.reduce((n,q)=>n+q.warnings.length,0)??0;
 return <main className={"home route-catalog profile-page limits-page "+(night?"night":"")}><header className="home-header"><a className="logo" href="#/" aria-label="Штурман AI, главная" onClick={()=>choose(null)}><Brand/></a><nav className={"home-nav"+(menu?" is-open":"")} id="limits-navigation" aria-label="Навигация" onKeyDown={e=>{if(e.key==="Escape")setMenu(false)}}><a href="#/trips">Мои поездки</a><a href="#/routes">Маршруты</a><a href="#/profile" aria-current="page">Личный кабинет</a></nav><button className="home-menu" type="button" aria-label={menu?"Закрыть меню":"Открыть меню"} aria-controls="limits-navigation" aria-expanded={menu} onClick={()=>setMenu(v=>!v)}>{menu?<X/>:<Menu/>}</button><button type="button" aria-label="Сменить тему" onClick={onTheme}>{night?<Sun/>:<Moon/>}</button>{state==="ready"?<button type="button" className="profile-header-exit" disabled={busy} onClick={exit}><LogOut size={17}/> Выйти</button>:<a className="mint" href={loginPath}>Войти</a>}</header>
 <CityScene className="home-hero"><div className="hero-eyebrow"><ChartNoAxesColumn size={17}/> ПРОЗРАЧНОСТЬ РАСХОДА</div><h1>Мои лимиты</h1><p>Знай, сколько возможностей Штурмана у тебя осталось.</p>{fixture&&<div className="route-fixture" role="note">Локальная учебная среда · только тестовый аккаунт</div>}</CityScene>
 <article className="published-results profile-content">
 {state==="checking"&&<div className="published-state" role="status">Загружаем лимиты…</div>}
 {state==="guest"&&<div className="published-state"><UserRound size={36}/><h2>{note||"Войди в личный кабинет"}</h2><p>{error||"Лимиты доступны только владельцу аккаунта."}</p><a className="primary" href={loginPath}>Войти <ArrowRight size={17}/></a></div>}
 {state==="error"&&<div className="published-state" role="alert"><AlertCircle size={34}/><h3>Не удалось загрузить лимиты</h3><p>{error}</p><button className="primary" type="button" onClick={()=>reload(v=>v+1)}>Повторить</button></div>}
 {state==="ready"&&data&&<>
 <AccountNavigation current="limits" disabled={busy}/>
 <div className="limits-intro"><div><div className="home-kicker">КВОТЫ АККАУНТА</div><h2>Остатки и использование</h2><p>Состояние на момент последней загрузки. Открытие страницы и обновление не расходуют квоты.</p>{updatedAt!==null&&<small>Проверено: {localTime(new Date(updatedAt).toISOString())}</small>}</div><button className="profile-outline" type="button" disabled={busy} onClick={()=>reload(v=>v+1)}><RotateCcw size={17}/> Обновить данные</button></div>
 {error&&<p role="alert" className="published-error">{error}</p>}
 <div className="limits-overview"><div className="profile-panel"><h3><CalendarClock size={22}/> Следующий сброс суток</h3><strong className="limits-hero-value">{localTime(data.resetAtUtc)}</strong><small>По времени устройства · {utcTime(data.resetAtUtc)}</small><p>В часовом поясе сервера: {data.resetAtLocal}. Месячные периоды считаются по календарным месяцам UTC.</p></div><div className="profile-panel"><h3><ShieldCheck size={22}/> Резерв путешественника</h3><strong className={"limits-hero-value "+(data.travelReserveActive?"reserve-active":"")}>{data.travelReserveActive?"Активен":"Не активен"}</strong><p>{data.travelReserveActive?"Даты активной поездки покрывают текущие сутки. Резерв доступен для поддерживаемых операций по правилам сервера.":"Резерв действует только в даты активной поездки; указанные остатки сейчас недоступны."}</p></div><div className="profile-panel"><h3><AlertCircle size={22}/> Предупреждения сервера</h3><strong className="limits-hero-value">{warningCount}</strong><p>{warningCount?"Все сообщения показаны в соответствующих карточках ниже.":"На момент проверки сервер не вернул предупреждений."}</p></div></div>
 <Generation data={data.fullGeneration}/>
 <div className="limits-intro limits-section-heading"><div><h2>Раздельные квоты</h2><p>Суточная и месячная квоты не складываются. Доступность конкретного действия определяет сервер.</p></div><span className="limits-type-count">{data.quotas.length} видов</span></div>
 <div className="limits-grid">{data.quotas.map(q=><QuotaCard key={q.type} q={q} active={data.travelReserveActive}/>)}</div>
 </>}
 </article><div className="home-footer"><Brand size={30}/><span>Локальный предпросмотр нового интерфейса</span></div></main>;
}
