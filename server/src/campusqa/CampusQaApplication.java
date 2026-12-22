package campusqa;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 宁事通 · 校园事务问答系统（Spring Boot 版）启动入口。
 *
 * <p>v2.2 起由 Spring Boot 3.5 + Spring Security + Spring JDBC + H2 承载，
 * 目录与工程规范对齐 Study_room 仓库：{@code server/src} 放源码、{@code server/resources} 放静态资源与配置、
 * {@code server/test} 放 JUnit 5 测试与路由快照。
 */
@SpringBootApplication
public class CampusQaApplication {

    public static void main(String[] args) {
        SpringApplication.run(CampusQaApplication.class, args);
    }
}