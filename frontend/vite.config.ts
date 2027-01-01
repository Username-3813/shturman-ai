import { defineConfig } from "vite";

// Local test backend only. Preserve same-origin cookies/CSRF; do not proxy OPS or external providers.
const paths=["/api/v1/demo","/api/v1/auth","/api/v1/users/me","/api/v1/limits","/api/v1/trips","/api/v1/trip-preparations"];
const accountPreview=process.env.SHTURMAN_ACCOUNT_PREVIEW==="1";
const backend=accountPreview?18086:18084,port=accountPreview?18087:18085;
const proxy=Object.fromEntries(paths.map(path=>[path,{target:"http://127.0.0.1:"+backend,changeOrigin:false}]));
export default defineConfig({server:{host:"127.0.0.1",port,strictPort:true,proxy},preview:{host:"127.0.0.1",port,strictPort:true,proxy}});
