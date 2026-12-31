package ru.shturmanai.db;

import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** The only export source is the current application and freshly migrated embedded PostgreSQL. */
final class ContractSnapshotV49 {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    private static final Set<String> VERBS=Set.of("get","post","put","patch","delete","head","options","trace");
    private static final Path API=Path.of("docs/api/openapi-v51.json");
    private static final Path DB=Path.of("docs/database/physical-schema-v42.md");
    private static final Path ER=Path.of("docs/database/relationships-v42.md");
    private ContractSnapshotV49(){}

    static void exportOrVerify(String raw,JdbcTemplate jdbc) throws Exception {
        var document=JSON.readValue(raw,new TypeReference<Map<String,Object>>(){});
        assertTrue(String.valueOf(document.get("openapi")).startsWith("3.1."));
        Map<String,Object> paths=map(document.get("paths"));
        assertTrue(paths.size()>40,"API snapshot cannot be empty/truncated");
        assertTrue(map(paths.get("/api/v1/trips")).containsKey("get"));
        assertTrue(map(paths.get("/api/v1/trips/{tripId}/opening-hours/refresh")).containsKey("post"));
        assertTrue(map(paths.get("/api/v1/trips/{tripId}/itinerary/jobs/latest")).containsKey("get"));
        var refresh=map(map(paths.get("/api/v1/auth/refresh")).get("post"));
        assertTrue(refresh.get("security").toString().contains("csrfHeader"));
        assertTrue(refresh.get("security").toString().contains("refreshCookie"));
        assertEquals(List.of(),map(map(paths.get("/api/v1/demo/templates")).get("get")).get("security"));
        assertEquals(List.of(),map(map(paths.get("/api/v1/auth/csrf")).get("get")).get("security"));
        var components=map(document.get("components"));
        var schemas=map(components.get("schemas"));
        assertTrue(schemas.keySet().stream().anyMatch(x->x.endsWith("ErrorResponse")));
        assertTrue(schemas.size()>30);
        validateRefs(document,document);
        var ids=new HashSet<String>();
        for(var path:paths.values()) for(var e:map(path).entrySet()) if(VERBS.contains(e.getKey())){
            var operation=map(e.getValue());
            String id=String.valueOf(operation.get("operationId"));
            assertNotEquals("null",id);
            assertTrue(ids.add(id),"Duplicate operationId "+id);
        }
        // Normalize the JSON key ordering, not its semantics. The API config fixes the relative server URL.
        String api=JSON.writerWithDefaultPrettyPrinter().writeValueAsString(sorted(document))+"\n";
        var columns=jdbc.queryForList("""
                SELECT c.relname table_name,a.attname column_name,format_type(a.atttypid,a.atttypmod) data_type,
                       a.attnotnull not_null,pg_get_expr(d.adbin,d.adrelid) default_value
                FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                JOIN pg_attribute a ON a.attrelid=c.oid AND a.attnum>0 AND NOT a.attisdropped
                LEFT JOIN pg_attrdef d ON d.adrelid=c.oid AND d.adnum=a.attnum
                WHERE n.nspname='public' AND c.relkind IN ('r','p')
                ORDER BY c.relname,a.attnum
                """);
        var constraints=jdbc.queryForList("""
                SELECT c.relname table_name,x.conname constraint_name,pg_get_constraintdef(x.oid,true) definition
                FROM pg_constraint x JOIN pg_class c ON c.oid=x.conrelid JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE n.nspname='public' ORDER BY c.relname,x.conname
                """);
        var indexes=jdbc.queryForList("""
                SELECT tablename table_name,indexname index_name,indexdef definition FROM pg_indexes
                WHERE schemaname='public' ORDER BY tablename,indexname
                """);
        var fks=jdbc.queryForList("""
                SELECT child.relname child_table,parent.relname parent_table,f.conname constraint_name,
                    NOT EXISTS(SELECT 1 FROM unnest(f.conkey) k(attnum) JOIN pg_attribute a
                      ON a.attrelid=f.conrelid AND a.attnum=k.attnum WHERE NOT a.attnotnull) required_parent,
                    EXISTS(SELECT 1 FROM pg_constraint u WHERE u.conrelid=f.conrelid AND u.contype IN ('p','u')
                        AND u.conkey @> f.conkey AND u.conkey <@ f.conkey) unique_child
                FROM pg_constraint f JOIN pg_class child ON child.oid=f.conrelid
                JOIN pg_class parent ON parent.oid=f.confrelid JOIN pg_namespace n ON n.oid=child.relnamespace
                WHERE f.contype='f' AND n.nspname='public' ORDER BY child.relname,f.conname
                """);
        assertFalse(columns.isEmpty());assertFalse(fks.isEmpty());
        String physical=physical(columns,constraints,indexes);
        String relationships=relationships(columns,fks);
        boolean export=Boolean.getBoolean("exportContracts");
        if(export){
            write(API,api);write(DB,physical);write(ER,relationships);
        } else {
            var previous=JSON.readValue(Files.readString(API),new TypeReference<Map<String,Object>>(){});
            assertEquals(contractShape(previous),contractShape(document),"OpenAPI paths/fields/security changed: regenerate and review snapshot");
            assertEquals(normalized(Files.readString(DB)),normalized(physical),"Physical schema changed: regenerate from migrations");
            assertEquals(normalized(Files.readString(ER)),normalized(relationships),"Foreign keys changed: regenerate diagram");
        }
        System.out.println("V49 contract: "+paths.size()+" paths, "+ids.size()+" operations, "+schemas.size()+" schema components; "
                +columns.stream().map(m->m.get("table_name")).distinct().count()+" tables, "+fks.size()+" foreign keys");
    }

    private static Map<String,Object> contractShape(Map<String,Object> doc){
        Map<String,Object> shape=new TreeMap<>();
        map(doc.get("paths")).forEach((path,value)->{
            map(value).forEach((verb,op)->{
                if(VERBS.contains(verb)){
                    var operation=map(op);
                    var entry=new TreeMap<String,Object>();
                    for(String key:List.of("operationId","security","parameters","requestBody","responses"))
                        if(operation.containsKey(key)) entry.put(key,operation.get(key));
                    shape.put(verb+" "+path,entry);
                }
            });
        });
        shape.put("schemas",map(map(doc.get("components")).get("schemas")));
        return shape;
    }
    private static void validateRefs(Object value,Map<String,Object> root){
        if(value instanceof Map<?,?> m){
            Object ref=m.get("$ref");
            if(ref instanceof String path && path.startsWith("#/")){
                Object node=root;
                for(String part:path.substring(2).split("/")) {
                    assertTrue(node instanceof Map<?,?>,"Invalid reference "+path);
                    node=((Map<?,?>)node).get(part.replace("~1","/").replace("~0","~"));
                    assertNotNull(node,"Unresolved OpenAPI reference "+path);
                }
            }
            m.values().forEach(x->validateRefs(x,root));
        } else if(value instanceof List<?> list) list.forEach(x->validateRefs(x,root));
    }
    private static Object sorted(Object value){
        if(value instanceof Map<?,?> m){
            Map<String,Object> out=new TreeMap<>();
            m.forEach((k,v)->out.put(k.toString(),sorted(v)));return out;
        }
        if(value instanceof List<?> list)return list.stream().map(ContractSnapshotV49::sorted).toList();
        return value;
    }
    @SuppressWarnings("unchecked")
    private static Map<String,Object> map(Object value){return (Map<String,Object>)value;}
    private static void write(Path path,String text)throws Exception{
        Files.createDirectories(path.getParent());Files.writeString(path,text,StandardCharsets.UTF_8);
    }
    private static String normalized(String text){return text.replace("\r\n","\n").stripTrailing();}
    private static String cell(Object value){
        return value==null?"—":value.toString().replace("|","\\|").replace("\n"," ").replace("\r"," ").replace("`","'");
    }
    private static String physical(List<Map<String,Object>> columns,List<Map<String,Object>> constraints,List<Map<String,Object>> indexes){
        var b=new StringBuilder("# Физическая модель PostgreSQL — V42\n\n")
            .append("Снимок каталога БД после применения миграций V1–V42 на пустой тестовой PostgreSQL. ")
            .append("Только метаданные public, без записей пользователей. Включена служебная таблица Flyway.\n\n");
        var tables=columns.stream().map(c->String.valueOf(c.get("table_name"))).distinct().toList();
        for(String table:tables){
            b.append("## ").append(table).append("\n\n| Столбец | Тип PostgreSQL | NOT NULL | Значение по умолчанию |\n|---|---|---|---|\n");
            for(var c:columns) if(table.equals(c.get("table_name")))
                b.append("| ").append(cell(c.get("column_name"))).append(" | ").append(cell(c.get("data_type")))
                    .append(" | ").append(Boolean.TRUE.equals(c.get("not_null"))?"Да":"Нет")
                    .append(" | ").append(cell(c.get("default_value"))).append(" |\n");
            b.append("\n**Ограничения**\n\n");
            for(var c:constraints)if(table.equals(c.get("table_name")))
                b.append("- ").append(cell(c.get("constraint_name"))).append(": ").append(cell(c.get("definition"))).append("\n");
            b.append("\n**Индексы**\n\n");
            for(var c:indexes)if(table.equals(c.get("table_name")))
                b.append("- ").append(cell(c.get("definition"))).append("\n");
            b.append("\n");
        }
        return b.toString().stripTrailing()+"\n";
    }
    private static String relationships(List<Map<String,Object>> columns,List<Map<String,Object>> fks){
        var b=new StringBuilder("# ER-диаграмма фактических внешних ключей — V42\n\n")
            .append("Построена из pg_constraint. Нулевая/единичная обязательность выводится из NOT NULL и уникальности FK. ")
            .append("Связи, обеспечиваемые кодом без FK, в диаграмму не включены. Полные типы и ограничения — в physical-schema-v42.md.\n\n")
            .append("```mermaid\nerDiagram\n");
        var tableNames=columns.stream().map(c->String.valueOf(c.get("table_name"))).distinct().toList();
        for(String table:tableNames) b.append("    ").append(table).append("\n");
        for(var f:fks){
            b.append("    ").append(f.get("parent_table"))
                    .append(Boolean.TRUE.equals(f.get("required_parent"))?" ||":" o|")
                    .append("--").append(Boolean.TRUE.equals(f.get("unique_child"))?"o| ":"o{ ")
                    .append(f.get("child_table")).append(" : \"").append(f.get("constraint_name")).append("\"\n");
        }
        return b.append("```\n").toString();
    }
}
