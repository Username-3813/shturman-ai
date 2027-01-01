import * as legacy from "../../src/main/resources/static/js/api.js";
import {recoveryConfig,recoveryError,type RecoveryConfig} from "./password-recovery-model.ts";
export async function readRecoveryConfig():Promise<RecoveryConfig>{return recoveryConfig(await legacy.api("GET","/api/v1/auth/password/config",undefined,{auth:false,retry:false}));}
export async function requestPasswordReset(body:{email:string;captchaToken:string}):Promise<void>{await legacy.api("POST","/api/v1/auth/password/request",body,{auth:false,retry:false});}
export async function confirmPasswordReset(body:{token:string;newPassword:string}):Promise<void>{await legacy.api("POST","/api/v1/auth/password/confirm",body,{auth:false,retry:false});legacy.clearTokens(true);}
export function describeRecoveryError(e:unknown,confirm:boolean){const status=e instanceof legacy.ApiError?e.status:null;const retryAfter=e instanceof legacy.ApiError?e.retryAfter:null;return {...recoveryError(status,confirm,retryAfter),retryAfter};}
