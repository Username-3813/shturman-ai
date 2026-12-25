package ru.shturmanai.controller;

import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import ru.shturmanai.exception.ExternalServiceException;
import ru.shturmanai.service.demo.DemoService;

import static ru.shturmanai.service.demo.DemoModels.*;

@RestController
@RequestMapping("/api/v1/demo")
public class DemoController {
    private final DemoService demo;
    private final boolean enabled;

    public DemoController(DemoService demo,@Value("${app.demo.enabled:true}") boolean enabled) {
        this.demo=demo;this.enabled=enabled;
    }

    @GetMapping("/templates")
    public ResponseEntity<Catalog> templates() {return noStore(demo.catalog(enabled));}

    @GetMapping("/templates/{id}")
    public ResponseEntity<View> open(@PathVariable String id) {
        requireEnabled();return noStore(demo.open(id));
    }

    @PostMapping(value="/action",consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<View> action(@Valid @RequestBody Command command) {
        requireEnabled();return noStore(demo.act(command));
    }

    @PostMapping(value="/chat",consumes=MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ChatResult> chat(@Valid @RequestBody Chat request) {
        requireEnabled();return noStore(demo.chat(request));
    }

    private void requireEnabled() {
        if(!enabled) throw new ExternalServiceException("Демонстрация отключена");
    }
    private static <T> ResponseEntity<T> noStore(T result) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result);
    }
}
