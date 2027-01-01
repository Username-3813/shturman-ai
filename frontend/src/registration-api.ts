import * as legacy from "../../src/main/resources/static/js/api.js";
import {registrationConfig,emailStatus,registrationError,unavailableResult,type RegistrationConfig,type EmailStatus} from "./registration-model.ts";
export const restoreSession=legacy.restoreSession as ()=>Promise<boolean>;
export const isLoggedIn=legacy.isLoggedIn as ()=>boolean;
export async function readRegistrationConfig():Promise<RegistrationConfig>{return registrationConfig(await legacy.api("GET","/api/v1/auth/registration-config",undefined,{auth:false,retry:false}));}
export async function createAccount(body:{fullName:string;email:string;password:string;captchaToken:string}){await legacy.api("POST","/api/v1/auth/register",body,{auth:false,retry:false});if(!legacy.isLoggedIn())throw Error("Сессия не подтверждена.");}
function requireAuth(){if(!legacy.isLoggedIn())throw new legacy.ApiError(401,{message:"Требуется вход"});}
export async function readEmailStatus():Promise<EmailStatus>{requireAuth();return emailStatus(await legacy.api("GET","/api/v1/users/me",undefined,{retry:true}));}
export async function requestEmail(){requireAuth();await legacy.api("POST","/api/v1/auth/email/request",undefined,{retry:false});}
export async function verifyEmail(body:{token:string}){requireAuth();await legacy.api("POST","/api/v1/auth/email/verify",body,{retry:false});}
export async function signOut(){await legacy.api("POST","/api/v1/auth/logout",undefined,{auth:false,retry:false});}
export function describeRegistrationError(e:unknown){const status=e instanceof legacy.ApiError?e.status:null;const retryAfter=e instanceof legacy.ApiError?e.retryAfter:null;return {status,message:registrationError(status,retryAfter),uncertain:unavailableResult(status),retryAfter};}
