import {existsSync} from "node:fs";
import {readFile,writeFile} from "node:fs/promises";
// A partial UI checkpoint is independently buildable and must not be indexed.
const guides=new URL("./build-guides.mjs",import.meta.url);
const catalog=new URL("./build-guide-catalog.mjs",import.meta.url);
if(existsSync(guides)) {
 await import(guides.href);
} else {
 if(process.env.SHTURMAN_PUBLIC_ORIGIN)throw new Error("Публикация недоступна: каталог и статьи ещё не утверждены.");
 const index=new URL("../dist/index.html",import.meta.url);
 const html=await readFile(index,"utf8");
 await writeFile(index,html.replace("</head>",'<meta name="robots" content="noindex,nofollow"></head>'));
 await writeFile(new URL("../dist/robots.txt",import.meta.url),"User-agent: *\nDisallow: /\n");
 console.log("Preview: indexing disabled; other screens are pending approval.");
}
if(existsSync(catalog)) {
 const {buildGuideCatalog}=await import(catalog.href);
 const result=await buildGuideCatalog();
 console.log("Guide catalog:",result.cities,"cities,",result.ready.length,"article pages present.");
}
