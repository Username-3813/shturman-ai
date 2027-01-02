import {routeUuid} from "./public-routes-api.ts";
export const loginDefaultPath="/trips";
export function safeReturnPath(value:unknown):string|null{
 if(typeof value!=="string")return null;
 if(["/favorites","/trips","/profile","/preferences","/limits","/prepare","/verify-email"].includes(value))return value;
 if(/^\/trips\/[1-9]\d{0,18}(?:\/overview)?$/.test(value))return value;
 if(value.startsWith("/routes/")&&routeUuid.test(value.slice(8)))return value;
 if(value.startsWith("/prepare/")&&routeUuid.test(value.slice(9)))return value;
 return null;
}
export function loginBody(email:string,password:string){
 const address=email.trim();
 if(!address||address.length>255||!/^[^\s@]+@[^\s@]+$/.test(address))throw Error("Укажи корректный адрес электронной почты.");
 if(!password.trim()||password.length>200)throw Error("Введи пароль (до 200 символов).");
 return {email:address,password};
}
export function loginError(status:number|null,retryAfter?:number|null){
 if(status===401)return {message:"Не удалось войти. Проверь email и пароль.",uncertain:false};
 if(status===429)return {message:"Слишком много попыток входа. "+(retryAfter&&Number.isSafeInteger(retryAfter)&&retryAfter>0?"Повтори не раньше чем через "+retryAfter+" с.":"Попробуй позже."),uncertain:false};
 if(status===400)return {message:"Проверь email и пароль.",uncertain:false};
 if(status===403)return {message:"Вход отклонён. Обнови страницу и попробуй снова.",uncertain:false};
 if(status===0||status===null||status>=500)return {message:"Не удалось подтвердить результат входа. Проверь сессию перед новой попыткой.",uncertain:true};
 return {message:"Войти не удалось. Попробуй позже.",uncertain:false};
}
