package ru.shturmanai.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class PageController {

    @GetMapping("/share/{token}")
    public String sharePage() {
        return "forward:/index.html";
    }
}