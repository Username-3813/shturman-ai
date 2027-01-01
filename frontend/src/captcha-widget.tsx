import {useEffect,useRef,useState} from "react";
import {ShieldCheck,RotateCcw} from "lucide-react";
import {loadCaptcha,type CaptchaApi} from "./smartcaptcha-sdk";
type Props={siteKey:string;onToken:(token:string)=>void;disabled:boolean;purpose?:string};
export default function CaptchaWidget({siteKey,onToken,disabled,purpose="регистрацию"}:Props){
 const target=useRef<HTMLDivElement>(null),tokenCallback=useRef(onToken);tokenCallback.current=onToken;
 const [enabled,setEnabled]=useState(false),[revision,setRevision]=useState(0),[status,setStatus]=useState(""),[failed,setFailed]=useState(false),[passed,setPassed]=useState(false);
 useEffect(()=>{
  if(!enabled)return;let active=true,rejected=false,widget:number|undefined,sdk:CaptchaApi|undefined;const subscriptions:(()=>void)[]=[];
  tokenCallback.current("");setStatus("Загружаем проверку…");setFailed(false);setPassed(false);
  const invalidate=(message:string)=>{if(!active)return;rejected=true;tokenCallback.current("");setPassed(false);setStatus(message);setFailed(true)};
  loadCaptcha().then(api=>{if(!active||!target.current)return;sdk=api;
   widget=api.render(target.current,{sitekey:siteKey,hl:"ru",callback:t=>{if(!active||rejected)return;const ok=typeof t==="string"&&!!t.trim()&&t.length<=4096;tokenCallback.current(ok?t:"");setPassed(ok);setStatus(ok?"Проверка пройдена.":"Пройди проверку.");setFailed(!ok)}});
   subscriptions.push(api.subscribe(widget,"token-expired",()=>invalidate("Проверка устарела. Пройди её заново.")),api.subscribe(widget,"network-error",()=>invalidate("Нет связи с CAPTCHA. Повтори загрузку.")),api.subscribe(widget,"javascript-error",()=>invalidate("Ошибка проверки. Повтори загрузку.")));
   setStatus("");
  }).catch(()=>invalidate("Не удалось загрузить CAPTCHA. Повтори попытку."));
  return()=>{active=false;for(const unsubscribe of subscriptions){try{unsubscribe()}catch{}}if(widget!==undefined){try{sdk?.destroy(widget)}catch{}}};
 },[siteKey,enabled,revision]);
 return <div className="registration-captcha"><div className="registration-captcha-title"><ShieldCheck size={18}/> Защита от спама</div>{!enabled?<><p>Проверку выполняет Yandex SmartCaptcha. Она нужна, чтобы защитить {purpose}.</p><button className="login-outline" type="button" disabled={disabled} onClick={()=>setEnabled(true)}>Загрузить проверку</button></>:<><div className="registration-widget" ref={target} aria-label="CAPTCHA"/>{status&&<p role={failed?"alert":"status"}>{status}</p>}{(failed||passed)&&<button type="button" className="login-outline" disabled={disabled} onClick={()=>setRevision(n=>n+1)}><RotateCcw size={15}/> Пройти заново</button>}</>}</div>;
}
