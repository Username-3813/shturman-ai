import {useEffect,useRef,useState,type FormEvent} from "react";
import {ArrowRight,ArrowLeft,Compass,Eye,EyeOff,ShieldCheck,Mail,Sun,Moon,Menu,X,LockKeyhole,CheckCircle2,AlertCircle,RotateCcw} from "lucide-react";
import {Brand,CityScene,useVisualCity} from "./city-scene";
import {safeReturnPath} from "./login-model.ts";
import {validPassword} from "./registration-model.ts";
import {recoveryRequest,recoveryConfirm,resetTokenFromHash,neutralMailMessage,type RecoveryConfig} from "./password-recovery-model.ts";
import {readRecoveryConfig,requestPasswordReset,confirmPasswordReset,describeRecoveryError} from "./password-recovery-api";
import CaptchaWidget from "./captcha-widget";
import "./login-page.css";
import "./registration-page.css";
import "./password-recovery-page.css";
type Props={night:boolean;onTheme:()=>void;returnPath?:string|null;confirmMode:boolean;onHome:()=>void};
const fixture=import.meta.env.VITE_SHTURMAN_CATALOG_FIXTURE==="1";
type Phase="checking"|"request"|"closed"|"sent"|"reset"|"invalid"|"done"|"error"|"uncertain";
export default function PasswordRecoveryPage({night,onTheme,returnPath,confirmMode}:Props){
 const {choose}=useVisualCity(),destination=safeReturnPath(returnPath),loginHref="#/login"+(destination?"?returnTo="+encodeURIComponent(destination):""),requestHref="#/password-recovery"+(destination?"?returnTo="+encodeURIComponent(destination):"");
 const [phase,setPhase]=useState<Phase>("checking"),[config,setConfig]=useState<RecoveryConfig|null>(null),[email,setEmail]=useState(""),[captchaToken,setCaptchaToken]=useState(""),[captchaVersion,bumpCaptcha]=useState(0),[password,setPassword]=useState(""),[repeat,setRepeat]=useState(""),[show,setShow]=useState(false),[busy,setBusy]=useState(false),[error,setError]=useState(""),[cooldown,setCooldown]=useState(0),[menu,setMenu]=useState(false),[revision,reload]=useState(0);
 // The opaque reset proof lives only in this component's memory; never local/session storage.
 const proof=useRef<string|null>(null),mounted=useRef(true),epoch=useRef(0),locked=useRef(false);
 useEffect(()=>{mounted.current=true;const e=++epoch.current;setError("");setPhase("checking");
  if(confirmMode){
   function capture(){const hash=location.hash;if(hash.startsWith("#/reset-password?")){proof.current=resetTokenFromHash(hash);history.replaceState(null,"",location.pathname+location.search+"#/reset-password");}setPhase(proof.current?"reset":"invalid");setPassword("");setRepeat("");setShow(false);}
   capture();
   const changed=()=>{if(location.hash.startsWith("#/reset-password?")){epoch.current++;capture();setError("");}};
   window.addEventListener("hashchange",changed);return()=>{mounted.current=false;epoch.current++;proof.current=null;window.removeEventListener("hashchange",changed)};
  }
  readRecoveryConfig().then(c=>{if(mounted.current&&e===epoch.current){setConfig(c);setPhase(c.enabled?"request":"closed")}}).catch(()=>{if(mounted.current&&e===epoch.current){setPhase("error");setError("Не удалось проверить доступность восстановления.")}});
  return()=>{mounted.current=false;epoch.current++;proof.current=null};
 },[confirmMode,revision]);
 useEffect(()=>{if(cooldown<=0)return;const t=window.setTimeout(()=>setCooldown(n=>Math.max(0,n-1)),1000);return()=>clearTimeout(t)},[cooldown]);
 async function submitRequest(event:FormEvent){event.preventDefault();if(phase!=="request"||!config?.enabled||locked.current||cooldown>0)return;let body;try{body=recoveryRequest(email,captchaToken)}catch(err){setError((err as Error).message);return;}
  const e=epoch.current;locked.current=true;setBusy(true);setError("");setCaptchaToken("");bumpCaptcha(n=>n+1);
  try{await requestPasswordReset(body);if(mounted.current&&e===epoch.current){setCooldown(60);setPhase("sent");}}
  catch(err){if(mounted.current&&e===epoch.current){const info=describeRecoveryError(err,false);setError(info.message);if(info.retryAfter&&info.retryAfter>0)setCooldown(Math.ceil(info.retryAfter));if(info.uncertain){setCooldown(60);setPhase("uncertain");}}}
  finally{locked.current=false;if(mounted.current)setBusy(false)}
 }
 async function submitConfirm(event:FormEvent){event.preventDefault();if(phase!=="reset"||!proof.current||locked.current||cooldown>0)return;let body;try{body=recoveryConfirm(proof.current,password,repeat)}catch(err){setError((err as Error).message);return;}
  const e=epoch.current;locked.current=true;setBusy(true);setError("");setPassword("");setRepeat("");setShow(false);
  try{await confirmPasswordReset(body);if(mounted.current&&e===epoch.current){proof.current=null;setPhase("done");}}
  catch(err){if(mounted.current&&e===epoch.current){const info=describeRecoveryError(err,true);setError(info.message);if(info.retryAfter&&info.retryAfter>0)setCooldown(Math.ceil(info.retryAfter));if(info.invalidLink||info.uncertain){proof.current=null;setPhase(info.invalidLink?"invalid":"uncertain");}}}
  finally{locked.current=false;if(mounted.current)setBusy(false)}
 }
 const title=phase==="done"?"Пароль изменён":confirmMode?"Новый пароль":"Восстановление пароля";
 return <main className={"home login-page recovery-page "+(night?"night":"")}><header className="home-header"><a className="logo" href="#/" aria-label="Штурман AI, главная" onClick={()=>choose(null)}><Brand/></a><nav className={"home-nav"+(menu?" is-open":"")} id="recovery-navigation" aria-label="Навигация" onKeyDown={e=>{if(e.key==="Escape")setMenu(false)}}><a href="/#cities">Вдохновение</a><a href="#/routes">Маршруты</a><a href="#/favorites">Избранное</a><a href="/guides/">Путеводители</a></nav><button className="home-menu" type="button" aria-label={menu?"Закрыть меню":"Открыть меню"} aria-controls="recovery-navigation" aria-expanded={menu} onClick={()=>setMenu(v=>!v)}>{menu?<X/>:<Menu/>}</button><button type="button" aria-label="Сменить тему" onClick={onTheme}>{night?<Sun/>:<Moon/>}</button><a className="mint" href={loginHref}>Войти</a></header>
 <CityScene className="login-scene"><div className="login-layout"><div className="login-intro"><div className="login-eyebrow"><Compass size={18}/> ТВОИ ПУТЕШЕСТВИЯ</div><h1>Вернись<br/>{" "}к своим маршрутам.</h1><p>Восстанови доступ к сохранённым поездкам и продолжай планировать.</p><span className="login-safe"><ShieldCheck size={19}/> Безопасность твоего аккаунта</span></div>
 <section className="login-card recovery-card" aria-label={title}><span className="login-icon">{phase==="done"?<CheckCircle2 size={29}/>:confirmMode?<LockKeyhole size={29}/>:<Mail size={29}/>}</span><div className="home-kicker">БЕЗОПАСНОСТЬ АККАУНТА</div><h2>{title}</h2><p className="login-subtitle">{phase==="done"?"Войди с новым паролем, чтобы продолжить.":confirmMode?"Задай новый пароль для своего аккаунта.":"Укажи подтверждённый email, чтобы получить ссылку."}</p>{fixture&&<div className="login-fixture">Учебная среда: только тестовые данные, реальные письма не отправляются.</div>}{error&&<p className="login-error" role="alert">{error}</p>}
 {phase==="checking"&&<p className="login-check" role="status">Проверяем доступность…</p>}
 {phase==="error"&&<button className="login-outline" type="button" onClick={()=>reload(v=>v+1)}><RotateCcw size={16}/> Повторить</button>}
 {phase==="closed"&&<div className="registration-closed"><AlertCircle size={25}/><h3>Восстановление пока недоступно</h3><p>Почтовый сервис или CAPTCHA ещё не настроены. Попробуй позже.</p><button className="login-outline" type="button" onClick={()=>reload(v=>v+1)}>Проверить доступность</button></div>}
 {phase==="request"&&config&&<form className="login-form" onSubmit={submitRequest}><label htmlFor="recovery-email">Электронная почта</label><div className="login-field"><Mail size={18}/><input id="recovery-email" type="email" autoComplete="email" required maxLength={255} value={email} onChange={e=>setEmail(e.target.value)} placeholder="you@example.com" disabled={busy}/></div><CaptchaWidget siteKey={config.captchaSiteKey} key={captchaVersion} onToken={setCaptchaToken} disabled={busy} purpose="восстановление пароля"/><button type="submit" className="primary" disabled={busy||cooldown>0||!email.trim()||!captchaToken}>{busy?"Отправляем…":cooldown>0?"Повтори через "+cooldown+" с":"Получить ссылку"}<ArrowRight size={18}/></button></form>}
 {phase==="sent"&&<div className="recovery-message"><div className="registration-note" role="status"><Mail size={18}/><span>{neutralMailMessage}</span></div><p>Ссылка действует 30 минут и используется один раз.</p><button type="button" className="login-outline" disabled={cooldown>0} onClick={()=>{setPhase("request");setCaptchaToken("");setError("");bumpCaptcha(n=>n+1);}}>{cooldown>0?"Повторить запрос через "+cooldown+" с":"Запросить новое письмо"}</button></div>}
 {phase==="reset"&&<form className="login-form" onSubmit={submitConfirm}><label htmlFor="reset-password">Новый пароль</label><div className="login-field"><LockKeyhole size={18}/><input id="reset-password" type={show?"text":"password"} autoComplete="new-password" value={password} required minLength={8} maxLength={72} onChange={e=>setPassword(e.target.value)} placeholder="Придумай пароль" disabled={busy}/><button type="button" aria-label={show?"Скрыть пароль":"Показать пароль"} aria-pressed={show} onClick={()=>setShow(v=>!v)} disabled={busy}>{show?<EyeOff size={20}/>:<Eye size={20}/>}</button></div><p className="registration-hint">От 8 символов, буква и цифра. Не более 72 байт.</p><label htmlFor="reset-repeat">Повтори пароль</label><div className="login-field"><LockKeyhole size={18}/><input id="reset-repeat" type={show?"text":"password"} autoComplete="new-password" required value={repeat} maxLength={72} onChange={e=>setRepeat(e.target.value)} placeholder="Повтори пароль" disabled={busy}/></div><div className="recovery-warning"><ShieldCheck size={18}/> После успешной смены пароля старые сессии аккаунта будут отозваны.</div><button type="submit" className="primary" disabled={busy||cooldown>0||!validPassword(password)||password!==repeat}>{busy?"Сохраняем…":cooldown>0?"Повтори через "+cooldown+" с":"Сохранить новый пароль"}<ArrowRight size={18}/></button></form>}
 {phase==="invalid"&&<div className="registration-closed"><AlertCircle size={25}/><h3>Ссылка недействительна или устарела</h3><p>Открой ссылку из письма заново или запроси новое письмо.</p><a className="primary" href={requestHref}>Запросить новую ссылку <ArrowRight size={18}/></a></div>}
 {phase==="uncertain"&&<div className="registration-closed">{confirmMode?<><a className="primary" href={loginHref}>Попробовать войти <ArrowRight size={18}/></a><a className="login-outline" href={requestHref}>Запросить новое письмо</a></>:<button className="login-outline" type="button" disabled={cooldown>0} onClick={()=>{setPhase("request");setCaptchaToken("");setError("");bumpCaptcha(n=>n+1)}}>{cooldown>0?"Повторить запрос через "+cooldown+" с":"Запросить новое письмо"}</button>}</div>}
 {phase==="done"&&<div className="recovery-message"><p className="registration-note" role="status">Пароль успешно изменён. Прежние сессии аккаунта завершены.</p><a className="primary" href={loginHref}>Войти с новым паролем <ArrowRight size={18}/></a></div>}
 <a className="login-demo" href={loginHref}><ArrowLeft size={16}/> Вернуться ко входу</a></section></div></CityScene><div className="home-footer"><Brand size={30}/><span>Локальный предпросмотр нового интерфейса</span></div></main>;
}
