import {existsSync} from "node:fs";
import {readFile,writeFile} from "node:fs/promises";
// UI-01 is independently buildable; do not index an incomplete checkout.
const guides=new URL("./build-guides.mjs",import.meta.url);
if(existsSync(guides)) {
 await import(guides.href);
} else {
 if(process.env.SHTURMAN_PUBLIC_ORIGIN)throw new Error("Публикация недоступна: каталог и статьи ещё не утверждены.");
 const index=new URL("../dist/index.html",import.meta.url);
 const html=await readFile(index,"utf8");
 await writeFile(index,html.replace("</head>",'<meta name="robots" content="noindex,nofollow"></head>'));
 await writeFile(new URL("../dist/robots.txt",import.meta.url),"User-agent: *\nDisallow: /\n");
 console.log("UI-01 preview: indexing disabled; other screens are pending approval.");
}
