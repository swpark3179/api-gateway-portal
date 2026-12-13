package com.shi.apigw.portal;

import com.shi.apigw.portal.backup.PendingRestore;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class PortalApplication {

    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(PortalApplication.class);
        // restore.sh 가 남긴 복원 요청을 DB 를 열기 전에 처리한다
        app.addListeners(new PendingRestore());
        app.run(args);
    }
}
