package ripple.common.config;

import javax.servlet.http.*;
import java.io.IOException;
import java.net.InetAddress;
import java.util.*;
import java.util.function.BiFunction;

/** No process execution or user supplied paths; serves inside the existing Jetty UI. */
public final class DemoSettingsServlet extends HttpServlet {
    private final String role;
    private final BiFunction<String,String,String> page;
    private final Properties active = new Properties();
    private final String token = UUID.randomUUID().toString();
    public DemoSettingsServlet(String role, BiFunction<String,String,String> page) {
        this.role = role;
        this.page = page;
        if (DemoSettings.enabled()) for (String key : DemoSettings.OPTIONS.keySet()) {
            String runtimeKey = key.startsWith("demo.") ? "ripple.storage.backend" : key;
            if (visible(key)) active.setProperty(key, RippleConfig.get(runtimeKey, DemoSettings.OPTIONS.get(key)[0]));
        }
    }
    private boolean visible(String key) {
        return !key.equals("demo." + (role.equals("server") ? "client" : "server") + ".backend")
            && !(role.equals("client") && (key.startsWith("ripple.sync.") || key.startsWith("ripple.delivery.")));
    }
    private boolean allowed(HttpServletRequest req) throws IOException {
        return DemoSettings.enabled() && InetAddress.getByName(req.getRemoteAddr()).isLoopbackAddress()
            && Arrays.asList("127.0.0.1", "localhost", "::1", "[::1]").contains(req.getServerName());
    }
    @Override protected void doGet(HttpServletRequest req, HttpServletResponse res) throws IOException {
        if (!allowed(req)) { res.sendError(403, "仅限本地演示环境"); return; }
        render(res, "");
    }
    @Override protected void doPost(HttpServletRequest req, HttpServletResponse res) throws IOException {
        req.setCharacterEncoding("UTF-8");
        if (!allowed(req) || !token.equals(req.getParameter("token"))) { res.sendError(403); return; }
        Properties submitted = new Properties();
        for (String key : req.getParameterMap().keySet()) {
            if (key.equals("token") || key.equals("revision")) continue;
            if (!DemoSettings.OPTIONS.containsKey(key) || !visible(key) || req.getParameterValues(key).length != 1) { res.sendError(400); return; }
            submitted.setProperty(key, req.getParameter(key));
        }
        try {
            DemoSettings.save(role, submitted, req.getParameter("revision"));
            render(res, "已保存。待重启两端后生效，请在项目目录执行 start-demo.cmd restart。");
        } catch (IllegalArgumentException e) {
            res.setStatus(400); render(res, e.getMessage());
        }
    }
    private void render(HttpServletResponse res, String feedback) throws IOException {
        Properties pending = DemoSettings.read();
        StringBuilder h = new StringBuilder("<style>.demo-card{background:#fff;border:1px solid #dbe3ee;border-radius:16px;padding:24px;margin:16px 0;box-shadow:0 8px 24px #1e3a5f0a}.demo-note{background:#edf5ff;border-left:4px solid #2563eb;padding:16px}.demo-grid{width:100%;border-collapse:collapse}.demo-grid td,.demo-grid th{padding:14px 10px;border-bottom:1px solid #e7edf5}.demo-grid select{padding:8px;border:1px solid #b8c7db;border-radius:8px;min-width:150px}.demo-save{background:#245bd7;color:white;border:0;border-radius:8px;padding:12px 24px}.demo-status{color:#a34a00;font-weight:600}</style>");
        h.append("<div class='demo-note'><strong>本地课堂演示 · ").append(role.equals("server") ? "服务端" : "客户端")
            .append("</strong><p>保存只写入演示目录，不会热切换。线协议和编码由两端共用，必须同时重启。</p><code>start-demo.cmd restart</code></div>");
        if (!feedback.isEmpty()) h.append("<p role='status' class='demo-note'>").append(DemoSettings.escape(feedback)).append("</p>");
        h.append("<div class='demo-card'><h3>运行配置选择</h3><form method='post'><input type='hidden' name='token' value='").append(token)
            .append("'><input type='hidden' name='revision' value='").append(DemoSettings.revision(pending)).append("'><table class='demo-grid'><tr><th>配置项 / 作用范围</th><th>当前生效</th><th>下次启动</th><th>状态</th></tr>");
        String[] labels = {"服务端存储后端", "客户端存储后端", "线协议 · packed 帧（两端）", "帧压缩（两端，依赖 packed）", "compact 消息编码（两端）", "复制聚合（服务端）", "投递顺序（服务端）"};
        int index = 0;
        for (String key : DemoSettings.OPTIONS.keySet()) {
            String label = labels[index++];
            if (!visible(key)) continue;
            String next = DemoSettings.value(pending, key), now = active.getProperty(key);
            h.append("<tr><td><label for='").append(key).append("'>").append(label).append("</label><br><small>").append(key).append("</small></td><td>")
                .append(DemoSettings.escape(now)).append("</td><td><select id='").append(key).append("' name='").append(key).append("'>");
            for (String option : DemoSettings.OPTIONS.get(key)) h.append("<option").append(option.equals(next) ? " selected" : "").append(">").append(option).append("</option>");
            h.append("</select></td><td class='demo-status'>").append(next.equals(now) ? "已生效" : "待重启").append("</td></tr>");
        }
        h.append("</table><p style='margin-top:20px'><button class='demo-save'>保存运行配置</button></p></form></div>")
            .append("<div class='demo-card'><h3>演示范围与依赖</h3><p>单个服务端可验证客户端读写；single / batch 和 ordered / unordered / key-ordered 控制服务端之间的复制，本演示没有第二服务端，不能观察跨服务端复制效果。</p><p>memory 重启丢失数据。其他后端按角色、类型隔离，切换后原数据保留但不迁移。PM 使用固定缓存目录，需要人工确认 demo.pm.ready=true；没有 PMCacheAdapter JNI 库时项目会回退到文件存储，不代表真实持久内存性能。</p><p><a href='/Config/Modify'>选择并编辑已有键值配置 →</a> · <a href='/Config/Get'>查看配置与历史</a></p></div>");
        res.setContentType("text/html;charset=UTF-8");
        res.setHeader("Cache-Control", "no-store");
        res.setHeader("Content-Security-Policy", "frame-ancestors 'none'");
        res.getWriter().print(page.apply("运行配置", h.toString()));
    }
}
