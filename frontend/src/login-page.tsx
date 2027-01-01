import {useEffect,useRef,useState,type FormEvent} from "react";
import {ArrowRight,ArrowLeft,Compass,Eye,EyeOff,ShieldCheck,LockKeyhole,Mail,Sun,Moon,Menu,X,LogOut,CheckCircle2} from "lucide-react";
import {Brand,CityScene,useVisualCity} from "./city-scene";
import {loginBody,safeReturnPath,loginDefaultPath} from "./login-model.ts";
import {restoreSession,signIn,signOut,describeLoginError} from "./login-api";
import {readEmailStatus} from "./registration-api";
import "./login-page.css";
const fixture=import.meta.env.VITE_SHTURMAN_CATALOG_FIXTURE==="1";
type Props={night:boolean;onTheme:()=>void;onHome:()=>void;returnPath?:string|null};
export default function LoginPage({night,onTheme,returnPath}:Props){
 const {choose}=useVisualCity();const destination=safeReturnPath(returnPath);
 const [email,setEmail]=useState(""),[password,setPassword]=useState(""),[visible,setVisible]=useState(false),[busy,setBusy]=useState(false),[status,setStatus]=useState<"checking"|"guest"|"authenticated">("checking"),[error,setError]=useState(""),[uncertain,setUncertain]=useState(false),[menu,setMenu]=useState(false);
 const mounted=useRef(true),locked=useRef(false),epoch=useRef(0);const passwordRef=useRef<HTMLInputElement>(null);
 function navigate(path:string){location.hash="#"+path;}
 async function afterAuth(turn:number){const profile=await readEmailStatus().catch(()=>null);if(!mounted.current||turn!==epoch.current)return;if(profile?.emailVerified===false){navigate("/verify-email"+(destination&&destination!=="/verify-email"?"?returnTo="+encodeURIComponent(destination):""));return;}if(destination)navigate(destination);else setStatus("authenticated");}
 useEffect(()=>{
  mounted.current=true;const e=epoch.current;
  restoreSession().then(ok=>{if(mounted.current&&e===epoch.current){if(ok)void afterAuth(e);else setStatus("guest")}});
  const changed=()=>{epoch.current++;setStatus("guest");setPassword("");setVisible(false);setError("Сессия изменилась. Войди снова, чтобы продолжить.");setUncertain(false);};
  window.addEventListener("session-expired",changed);window.addEventListener("session-changed",changed);
  return()=>{mounted.current=false;epoch.current++;window.removeEventListener("session-expired",changed);window.removeEventListener("session-changed",changed)};
 },[destination]);
 async function submit(e:FormEvent){
  e.preventDefault();if(locked.current||status!=="guest"||uncertain)return;
  let body;try{body=loginBody(email,password)}catch(err){setError((err as Error).message);return;}
  locked.current=true;setBusy(true);setError("");const turn=epoch.current;
  try{await signIn(body);if(mounted.current&&turn===epoch.current){setPassword("");setVisible(false);setUncertain(false);await afterAuth(turn)}}
  catch(err){if(mounted.current&&turn===epoch.current){const info=describeLoginError(err);setError(info.message);setUncertain(info.uncertain);setPassword("");setVisible(false);if(!info.uncertain)passwordRef.current?.focus();}}
  finally{locked.current=false;if(mounted.current)setBusy(false)}
 }
 async function checkAgain(){
  if(locked.current)return;locked.current=true;setBusy(true);const turn=epoch.current;
  try{const logged=await restoreSession();if(mounted.current&&turn===epoch.current){setUncertain(false);setError(logged?"":"Активная сессия не подтверждена. Можно войти снова.");if(logged){await afterAuth(turn);}}}
  finally{locked.current=false;if(mounted.current)setBusy(false)}
 }
 async function logout(){
  if(locked.current)return;locked.current=true;setBusy(true);setError("");const turn=epoch.current;
  try{await signOut();if(mounted.current&&turn===epoch.current){setEmail("");setPassword("");setVisible(false);setStatus("guest");choose(null);setUncertain(false);}}
  catch(err){if(mounted.current&&turn===epoch.current){setError("Не удалось подтвердить выход. Проверь соединение и повтори выход.");}}
  finally{locked.current=false;if(mounted.current)setBusy(false)}
 }
 const registerHref="#/register"+(destination?"?returnTo="+encodeURIComponent(destination):"");
 const recoveryHref="#/password-recovery"+(destination?"?returnTo="+encodeURIComponent(destination):"");
 return <main className={"home login-page "+(night?"night":"")}><header className="home-header"><a className="logo" href="#/" aria-label="Штурман AI, главная" onClick={()=>choose(null)}><Brand/></a><nav className={"home-nav"+(menu?" is-open":"")} id="login-navigation" aria-label="Навигация" onKeyDown={e=>{if(e.key==="Escape")setMenu(false)}}><a href="/#cities">Вдохновение</a><a href="#/routes">Маршруты</a><a href="#/favorites">Избранное</a><a href="/guides/">Путеводители</a></nav><button className="home-menu" type="button" aria-label={menu?"Закрыть меню":"Открыть меню"} aria-controls="login-navigation" aria-expanded={menu} onClick={()=>setMenu(v=>!v)}>{menu?<X/>:<Menu/>}</button><button type="button" aria-label="Сменить тему" onClick={onTheme}>{night?<Sun/>:<Moon/>}</button><a className="mint" href={status==="authenticated"?"#/trips":"#/demo"}>{status==="authenticated"?"Мои поездки":"Демо"}</a></header>
 <CityScene className="login-scene"><div className="login-layout"><div className="login-intro"><div className="login-eyebrow"><Compass size={18}/> ТВОИ ПУТЕШЕСТВИЯ</div><h1>Россия.<br/>{" "}Открой её заново.</h1><p>Все маршруты, планы и впечатления в одном личном пространстве.</p><span className="login-safe"><ShieldCheck size={19}/> Безопасное сохранение поездок</span></div>
 <section className="login-card" aria-label="Вход в аккаунт"><span className="login-icon">{status==="authenticated"?<CheckCircle2 size={29}/>:<LockKeyhole size={29}/>}</span><div className="home-kicker">ЛИЧНОЕ ПРОСТРАНСТВО</div><h2>{status==="authenticated"?"Ты уже вошёл":"С возвращением!"}</h2><p className="login-subtitle">{status==="authenticated"?"Сессия активна. Продолжай планировать путешествия.":"Войди, чтобы продолжить планировать путешествия."}</p>{fixture&&<div className="login-fixture">Локальная учебная среда</div>}
 {error&&<p className="login-error" role="alert">{error}</p>}
 {status==="checking"?<p className="login-check" role="status">Проверяем сессию…</p>:status==="authenticated"?<div className="login-connected"><a className="primary" href={"#"+(destination||loginDefaultPath)}>Мои поездки <ArrowRight size={18}/></a><a className="login-outline" href="#/profile">Личный кабинет</a><a className="login-outline" href="#/favorites">Избранное</a><a className="login-outline" href="#/verify-email">Подтвердить электронную почту</a><button type="button" className="login-outline" onClick={logout} disabled={busy}><LogOut size={17}/> {busy?"Выходим…":"Выйти из аккаунта"}</button></div>:<><form className="login-form" onSubmit={submit}><label htmlFor="login-email">Электронная почта</label><div className="login-field"><Mail size={18}/><input id="login-email" type="email" autoComplete="email" required maxLength={255} value={email} onChange={e=>{setEmail(e.target.value);if(!uncertain)setError("")}} placeholder="you@example.com" disabled={busy||uncertain}/></div><div className="login-password-label"><label htmlFor="login-password">Пароль</label><a href={recoveryHref}>Забыли пароль?</a></div><div className="login-field"><LockKeyhole size={18}/><input ref={passwordRef} id="login-password" type={visible?"text":"password"} autoComplete="current-password" required maxLength={200} value={password} onChange={e=>{setPassword(e.target.value);if(!uncertain)setError("")}} placeholder="Введите пароль" disabled={busy||uncertain}/><button type="button" disabled={busy||uncertain} aria-label={visible?"Скрыть пароль":"Показать пароль"} aria-pressed={visible} onClick={()=>setVisible(v=>!v)}>{visible?<EyeOff size={20}/>:<Eye size={20}/>}</button></div><button className="primary" type="submit" disabled={busy||uncertain}>{busy?"Входим…":"Войти"}<ArrowRight size={18}/></button>{uncertain&&<button type="button" className="login-outline" disabled={busy} onClick={checkAgain}>Проверить сессию</button>}</form><p className="login-bottom">Нет аккаунта? <a href={registerHref}>Зарегистрироваться</a></p></>}
 <a className="login-demo" href="#/demo"><ArrowLeft size={16}/> Посмотреть демо без аккаунта</a></section></div></CityScene>
 <div className="home-footer"><Brand size={30}/><span>Локальный предпросмотр нового интерфейса</span></div></main>;
}
