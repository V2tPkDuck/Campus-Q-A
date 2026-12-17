package campusqa.platform;

import campusqa.qa.Retriever;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

/**
 * 把 Spring Boot 自动配置的 DataSource（HikariCP + H2）交给 {@link Db}。
 * 构造器注入保证在其它 Bean 使用 {@link Db} 之前完成挂载；
 * 切换数据源（例如测试里多个内存库交替使用）时同步清空检索索引缓存。
 */
@Configuration
public class DbConfig {

    public DbConfig(DataSource dataSource) {
        Db.attach(dataSource);
        Retriever.invalidate();
    }
}