import { defineConfig } from "vite";

// Local test backend only. Preserve same-origin cookies/CSRF; do not proxy OPS or external providers.
const paths=["/api/v1/demo","/api/v1/auth","/api/v1/users/me","/api/v1/limits","/api/v1/trips","/api/v1/trip-preparations","/api/v1/itinerary/jobs","/api/v1/config","/api/v1/public-routes"];
const accountPreview=process.env.SHTURMAN_ACCOUNT_PREVIEW==="1";
const catalogPreview=process.env.SHTURMAN_CATALOG_PREVIEW==="1";
const detailPreview=process.env.SHTURMAN_DETAIL_PREVIEW==="1";
const registrationPreview=process.env.SHTURMAN_REGISTRATION_PREVIEW==="1";
const recoveryPreview=process.env.SHTURMAN_RECOVERY_PREVIEW==="1";
const profilePreview=process.env.SHTURMAN_PROFILE_PREVIEW==="1";
const travelerPreview=process.env.SHTURMAN_TRAVELER_PREVIEW==="1";
const limitsPreview=process.env.SHTURMAN_LIMITS_PREVIEW==="1";
const tripsPreview=process.env.SHTURMAN_TRIPS_PREVIEW==="1";
const preparationPreview=process.env.SHTURMAN_PREPARATION_PREVIEW==="1";
const itineraryPreview=process.env.SHTURMAN_ITINERARY_PREVIEW==="1";
const backend=itineraryPreview?18106:preparationPreview?18104:tripsPreview?18102:limitsPreview?18100:travelerPreview?18098:profilePreview?18096:recoveryPreview?18094:registrationPreview?18092:detailPreview?18090:catalogPreview?18088:accountPreview?18086:18084,port=itineraryPreview?18107:preparationPreview?18105:tripsPreview?18103:limitsPreview?18101:travelerPreview?18099:profilePreview?18097:recoveryPreview?18095:registrationPreview?18093:detailPreview?18091:catalogPreview?18089:accountPreview?18087:18085;
const proxy=Object.fromEntries(paths.map(path=>[path,{target:"http://127.0.0.1:"+backend,changeOrigin:false}]));
export default defineConfig({server:{host:"127.0.0.1",port,strictPort:true,proxy},preview:{host:"127.0.0.1",port,strictPort:true,proxy}});
