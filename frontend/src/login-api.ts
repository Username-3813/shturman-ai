import * as legacy from "../../src/main/resources/static/js/api.js";
import {loginError} from "./login-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
export const isLoggedIn=legacy.isLoggedIn as ()=>boolean;
export async function signIn(body:{email:string;password:string}):Promise<void>{
 await legacy.api("POST","/api/v1/auth/login",body,{auth:false,retry:false});
 if(!legacy.isLoggedIn())throw new Error("Сессия не подтверждена.");
}
export async function signOut():Promise<void>{await legacy.api("POST","/api/v1/auth/logout",undefined,{auth:false,retry:false});}
export function describeLoginError(error:unknown){return error instanceof legacy.ApiError?loginError(error.status,error.retryAfter):loginError(null);}
