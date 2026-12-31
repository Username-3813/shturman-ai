package ru.shturmanai.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.servers.Server;
import org.springdoc.core.customizers.OpenApiCustomizer;
import java.util.List;
import java.util.Set;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI shturmanAiOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Штурман AI API")
                        .description("API для планирования путешествий по России с AI-ассистентом")
                        .version("1.0"))
                .servers(List.of(new Server().url("/").description("Текущее окружение приложения")))
                .components(new Components().addSecuritySchemes("bearerAuth",
                        new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").bearerFormat("JWT"))
                        .addSecuritySchemes("csrfHeader",new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER).name("X-CSRF-TOKEN")
                                .description("Получить токен через GET /api/v1/auth/csrf; браузер сохраняет HttpOnly CSRF-cookie автоматически."))
                        .addSecuritySchemes("refreshCookie",new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE).name("__Host-shturman-refresh")
                                .description("HttpOnly cookie; в локальном HTTP dev/test используется shturman-dev-refresh.")))
                .addSecurityItem(new SecurityRequirement().addList("bearerAuth"));
    }

    /** Align the generated documentation with the actual SecurityConfig, without changing permissions. */
    @Bean
    public OpenApiCustomizer apiSecurityContract(){
        Set<String> publicGet=Set.of("/api/v1/auth/csrf","/api/v1/auth/registration-config","/api/v1/auth/password/config",
                "/api/v1/share/{token}","/api/v1/public-routes","/api/v1/public-routes/{id}",
                "/api/v1/demo/templates","/api/v1/demo/templates/{id}","/api/v1/config","/api/ping","/api/live","/share/{token}");
        Set<String> publicPost=Set.of("/api/v1/auth/login","/api/v1/auth/register","/api/v1/auth/refresh","/api/v1/auth/logout",
                "/api/v1/auth/password/request","/api/v1/auth/password/confirm","/api/v1/demo/action","/api/v1/demo/chat");
        return api->{
            var error=io.swagger.v3.core.converter.ModelConverters.getInstance(true).resolveAsResolvedSchema(
                    new io.swagger.v3.core.converter.AnnotatedType(ru.shturmanai.dto.response.ErrorResponse.class).resolveAsRef(true));
            error.referencedSchemas.forEach(api.getComponents()::addSchemas);
            api.getComponents().addResponses("ApiError",new ApiResponse()
                    .description("Стандартная ошибка API; HTTP-статус и необязательный code определяются причиной.")
                    .content(new Content().addMediaType("application/json",new MediaType().schema(error.schema))));
            api.getPaths().forEach((path,item)->item.readOperationsMap().forEach((method,operation)->{
                operation.setOperationId(method.name().toLowerCase(java.util.Locale.ROOT)+"_"+path.replaceAll("[^A-Za-z0-9]+","_").replaceAll("^_|_$",""));
                boolean open=method==PathItem.HttpMethod.GET&&publicGet.contains(path)
                        ||method==PathItem.HttpMethod.POST&&publicPost.contains(path);
                boolean csrf=path.startsWith("/api/v1/auth/") && !Set.of(PathItem.HttpMethod.GET,PathItem.HttpMethod.HEAD,PathItem.HttpMethod.OPTIONS,PathItem.HttpMethod.TRACE).contains(method);
                if(open || csrf) {
                    var requirement=new SecurityRequirement();
                    if(!open) requirement.addList("bearerAuth");
                    if(csrf) requirement.addList("csrfHeader");
                    if(path.equals("/api/v1/auth/refresh")) requirement.addList("refreshCookie");
                    operation.setSecurity(requirement.isEmpty()?List.of():List.of(requirement));
                }
                if(path.startsWith("/api/") && operation.getResponses()!=null && !operation.getResponses().containsKey("default"))
                    operation.getResponses().addApiResponse("default",new ApiResponse().$ref("#/components/responses/ApiError"));
            }));
        };
    }
}