package edu.nbu.campusqa;

import com.sun.net.httpserver.HttpServer;
import edu.nbu.campusqa.api.Api;
import edu.nbu.campusqa.core.Config;
import edu.nbu.campusqa.core.Db;
import edu.nbu.campusqa.seed.Schema;
import edu.nbu.campusqa.seed.Seeder;
import edu.nbu.campusqa.service.Retriever;

import java.net.BindException;
import java.net.InetSocketAddress;
import java.util.concurrent.Executors;

/**
 * 启动入口：初始化数据库 → 建表 → 首次导入种子数据 → 启动 HTTP 服务。
 */
public final class App {

    public static void main(String[] args) throws Exception {
        long start = System.currentTimeMillis();

        Db.init(Config.DB_FILE);
        Db.with(conn -> {
            Schema.migrate(conn);
            return null;
        });
        Seeder.seedIfEmpty();
        Retriever.invalidate();

        Api api = new Api();
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(Config.PORT), 0);
        } catch (BindException e) {
            System.out.println();
            System.out.println("[启动失败] 端口 " + Config.PORT + " 已被占用。");
            System.out.println("可能已经有一个实例在运行，或者换一个端口：");
            System.out.println("    set CQA_PORT=8081 && 启动系统.cmd");
            System.exit(1);
            return;
        }
        server.createContext("/", exchange -> {
            try {
                api.handle(exchange);
            } catch (Exception e) {
                e.printStackTrace();
                exchange.close();
            }
        });
        server.setExecutor(Executors.newFixedThreadPool(32));
        server.start();

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(0);
            System.out.println("\n服务已停止。");
        }));

        String url = "http://127.0.0.1:" + Config.PORT + "/";
        System.out.println();
        System.out.println("==================================================================");
        System.out.println("  " + Config.APP_NAME + "  " + Config.APP_VERSION);
        System.out.println("==================================================================");
        System.out.println("  访问地址 : " + url);
        System.out.println("  数据库   : " + Config.DB_FILE);
        System.out.println("  知识条目 : " + Db.count("SELECT COUNT(*) AS n FROM kb_items") + " 条（其中已发布 "
                + Db.count("SELECT COUNT(*) AS n FROM kb_items WHERE status='published'") + " 条）");
        System.out.println("  启动耗时 : " + (System.currentTimeMillis() - start) + " ms");
        System.out.println();
        System.out.println("  演示账号（密码均为 " + Config.DEMO_PASSWORD + "）");
        System.out.println("    学生   20230001 张小满 / 20230002 林清和 / 20230003 周予安");
        System.out.println("    业务    jwc01 王老师（教务处） / xsc01 陈老师（学生处）");
        System.out.println("    审核    review01 李老师 / review02 赵老师");
        System.out.println();
        System.out.println("  按 Ctrl+C 停止服务");
        System.out.println("==================================================================");
    }
}
