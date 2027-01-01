export type RegistrationConfig={registrationEnabled:boolean;captchaSiteKey:string;emailVerificationRequired:true};
export type EmailStatus={id:number;email:string;emailVerified:boolean};
export function registrationConfig(value:unknown):RegistrationConfig{
 if(!value||typeof value!=="object")throw Error("Некорректная конфигурация регистрации.");
 const c=value as Record<string,unknown>;
 if(typeof c.registrationEnabled!=="boolean"||typeof c.captchaSiteKey!=="string"||c.emailVerificationRequired!==true||c.captchaSiteKey.length>4096||(c.registrationEnabled&&!c.captchaSiteKey.trim()))throw Error("Некорректная конфигурация регистрации.");
 return {registrationEnabled:c.registrationEnabled,captchaSiteKey:c.registrationEnabled?c.captchaSiteKey:"",emailVerificationRequired:true};
}
export function emailStatus(value:unknown):EmailStatus{
 if(!value||typeof value!=="object")throw Error("Не удалось проверить статус почты.");
 const p=value as Record<string,unknown>;
 if(typeof p.id!=="number"||!Number.isSafeInteger(p.id)||p.id<1||typeof p.email!=="string"||!p.email.trim()||typeof p.emailVerified!=="boolean")throw Error("Не удалось проверить статус почты.");
 return {id:p.id,email:p.email,emailVerified:p.emailVerified};
}
export function validPassword(password:string){return password.length>=8&&password.length<=72&&new TextEncoder().encode(password).length<=72&&/\p{L}/u.test(password)&&/\d/.test(password)&&!/[\r\n]/.test(password);}
export function registrationBody(fullName:string,email:string,password:string,repeat:string,captchaToken:string){
 const name=fullName.trim(),address=email.trim();
 if(!name||name.length>255)throw Error("Укажи имя (до 255 символов).");
 if(!address||address.length>255||!/^[^\s@]+@[^\s@]+$/.test(address))throw Error("Укажи корректный email.");
 if(!validPassword(password))throw Error("Пароль от 8 символов, с буквой и цифрой, максимум 72 байта.");
 if(password!==repeat)throw Error("Пароли не совпадают.");
 if(!captchaToken.trim()||captchaToken.length>4096)throw Error("Пройди CAPTCHA.");
 return {fullName:name,email:address,password,captchaToken};
}
export function emailCode(raw:string){const token=raw.trim();if(!/^[A-Za-z0-9_-]{43}$/.test(token))throw Error("Введи полный код из письма (43 символа).");return {token};}
export function unavailableResult(status:number|null){return status===null||status===0||status>=500;}
export function registrationError(status:number|null,retryAfter?:number|null){
 if(status===429)return "Лимит запросов исчерпан. "+(retryAfter&&retryAfter>0?"Повтори не раньше чем через "+retryAfter+" с.":"Попробуй позже.");
 if(status===401)return "Сессия завершена. Войди снова.";
 if(status===409)return "Не удалось создать аккаунт. Если он уже существует, войди.";
 if(status===400)return "Проверь данные и пройди новую CAPTCHA.";
 if(status===403)return "Запрос отклонён. Обнови страницу.";
 if(unavailableResult(status))return "Не удалось подтвердить результат запроса. Проверь сессию или статус почты перед повтором.";
 return "Не удалось выполнить запрос. Попробуй позже.";
}
