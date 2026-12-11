package org.myloganalyzer;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
class DataMode {
    private static final String KEY = "mla.dummy";

    static boolean dummy(HttpServletRequest request) {
        var session = request.getSession(false);
        return session == null || !Boolean.FALSE.equals(session.getAttribute(KEY));
    }

    @PostMapping("/data-mode")
    String change(@RequestParam boolean enabled, @RequestParam(defaultValue = "/") String returnTo,
                  HttpServletRequest request) {
        request.getSession().setAttribute(KEY, enabled);
        String path = returnTo.matches("/(?:console(?:/[a-z0-9-]+){1,4}|collector)?") ? returnTo : "/";
        return "redirect:" + path;
    }

    @GetMapping("/console/sample/logs")
    ResponseEntity<Resource> downloadSample() {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename("myla-quick.ndjson").build().toString())
            .body(new ClassPathResource("demo/quick.ndjson"));
    }
}
