import {validPassword,emailCode} from "./registration-model.ts";
export type RecoveryConfig={enabled:boolean;captchaSiteKey:string};
export function recoveryConfig(value:unknown):RecoveryConfig{
 if(!value||typeof value!=="object")throw Error("Некорректная конфигурация восстановления.");
 const c=value as Record<string,unknown>;
 if(typeof c.enabled!=="boolean"||typeof c.captchaSiteKey!=="string"||c.captchaSiteKey.length>4096||(c.enabled&&!c.captchaSiteKey.trim()))throw Error("Некорректная конфигурация восстановления.");
 return {enabled:c.enabled,captchaSiteKey:c.enabled?c.captchaSiteKey:""};
}
export function recoveryRequest(email:string,captchaToken:string){
 const address=email.trim();if(!address||address.length>255||!/^[^\s@]+@[^\s@]+$/.test(address))throw Error("Укажи корректный email.");
 if(!captchaToken.trim()||captchaToken.length>4096)throw Error("Пройди CAPTCHA.");
 return {email:address,captchaToken};
}
export function resetTokenFromHash(hash:string):string|null{
 if(!hash.startsWith("#/reset-password?"))return null;
 const query=new URLSearchParams(hash.slice("#/reset-password?".length));
 const tokens=query.getAll("token");if(tokens.length!==1||!/^[A-Za-z0-9_-]{43}$/.test(tokens[0]))return null;
 return tokens[0];
}
export function recoveryConfirm(token:string,password:string,repeat:string){
 if(!validPassword(password))throw Error("Пароль от 8 символов, с буквой и цифрой, максимум 72 байта.");
 if(password!==repeat)throw Error("Пароли не совпадают.");
 return {...emailCode(token),newPassword:password};
}
export const neutralMailMessage="Если адрес подтверждён, письмо восстановления будет отправлено. Проверь входящие и папку «Спам».";
export function recoveryError(status:number|null,confirm:boolean,retryAfter?:number|null){
 if(status===429)return {message:"Слишком много запросов. "+(retryAfter&&retryAfter>0?"Повтори не раньше чем через "+retryAfter+" с.":"Попробуй позже."),uncertain:false,invalidLink:false};
 if(status===400&&confirm)return {message:"Ссылка недействительна или устарела. Запроси новое письмо.",uncertain:false,invalidLink:true};
 if(status===400)return {message:"Проверь email и пройди новую CAPTCHA.",uncertain:false,invalidLink:false};
 if(status===403)return {message:"Запрос отклонён. Обнови страницу или открой ссылку из письма заново.",uncertain:false,invalidLink:false};
 if(status===0||status===null||status>=500)return {message:confirm?"Не удалось подтвердить смену пароля. Попробуй войти с новым паролем; если не получится, запроси новое письмо.":"Не удалось подтвердить результат запроса. Проверь почту перед повторной отправкой.",uncertain:true,invalidLink:false};
 return {message:"Не удалось выполнить запрос. Попробуй позже.",uncertain:false,invalidLink:false};
}
