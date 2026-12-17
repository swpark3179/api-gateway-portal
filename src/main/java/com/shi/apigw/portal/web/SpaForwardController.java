package com.shi.apigw.portal.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * React 라우터가 처리하는 화면 경로를 새로고침/직접 접속해도 index.html 이 나오게 한다.
 * 새 화면 경로를 추가하면 여기에도 추가한다.
 */
@Controller
public class SpaForwardController {

    @GetMapping({"/login", "/consumers", "/consumers/{env}/{username}", "/routes", "/routes/import", "/routes/{env}/{id}",
            "/services", "/services/{env}/{id}", "/upstreams", "/upstreams/{env}/{id}", "/me", "/faq",
            "/admin", "/admin/users", "/admin/groups", "/admin/audit", "/admin/backups", "/admin/wiki"})
    public String forward() {
        return "forward:/index.html";
    }
}
