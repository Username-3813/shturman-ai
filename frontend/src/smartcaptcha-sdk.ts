// Official SmartCaptcha widget (advanced method): https://yandex.cloud/ru/docs/smartcaptcha/concepts/widget-methods
export type CaptchaApi={render:(container:HTMLElement,params:{sitekey:string;hl:"ru";callback:(token:string)=>void})=>number;subscribe:(id:number,event:"token-expired"|"network-error"|"javascript-error",callback:()=>void)=>()=>void;destroy:(id:number)=>void;reset:(id:number)=>void};
type CaptchaWindow=Window&{smartCaptcha?:CaptchaApi;shturmanSmartCaptchaReady?:()=>void};
let loading:Promise<CaptchaApi>|null=null;
export function loadCaptcha():Promise<CaptchaApi>{
 const w=window as CaptchaWindow;
 if(w.smartCaptcha)return Promise.resolve(w.smartCaptcha);
 if(loading)return loading;
 loading=new Promise((resolve,reject)=>{
  const script=document.createElement("script");let settled=false;
  const finish=(ok:boolean)=>{if(settled)return;settled=true;clearTimeout(timer);delete w.shturmanSmartCaptchaReady;if(ok&&w.smartCaptcha){resolve(w.smartCaptcha);}else{script.remove();reject(Error("Сервис CAPTCHA недоступен. Попробуй загрузить проверку ещё раз."));}};
  const timer=window.setTimeout(()=>finish(false),12000);
  w.shturmanSmartCaptchaReady=()=>finish(true);
  script.src="https://smartcaptcha.cloud.yandex.ru/captcha.js?render=onload&onload=shturmanSmartCaptchaReady";script.async=true;script.onerror=()=>finish(false);document.head.appendChild(script);
 });
 loading=loading.catch(e=>{loading=null;throw e;});
 return loading;
}
