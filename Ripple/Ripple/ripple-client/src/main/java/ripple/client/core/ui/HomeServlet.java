// Copyright (c) 2023 Institute of Software, Chinese Academy of Sciences
// Ripple is licensed under Mulan PSL v2.
// You can use this software according to the terms and conditions of the Mulan PSL v2.
// You may obtain a copy of Mulan PSL v2 at:
//          http://license.coscl.org.cn/MulanPSL2
// THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY KIND,
// EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO NON-INFRINGEMENT,
// MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
// See the Mulan PSL v2 for more details.

package ripple.client.core.ui;

import org.eclipse.jetty.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ripple.client.RippleClient;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

/**
 * @author Zhen Tang
 */
public class HomeServlet extends BaseServlet {
    private static final Logger LOGGER = LoggerFactory.getLogger(HomeServlet.class);

    public HomeServlet(RippleClient client) {
        super(client);
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        LOGGER.info("[HomeServlet] Receive GET request.");

        StringBuilder stringBuilder = new StringBuilder();
        if (ripple.common.config.DemoSettings.enabled()) stringBuilder.append("<p class=\"alert alert-primary\"><a href=\"/Runtime\"><strong>运行配置 → 选择存储、线协议与编码</strong></a> · 保存后使用 start-demo.cmd restart 生效</p>");
        stringBuilder.append("                <p>\n");
        stringBuilder.append("                    ").append(this.getClient().getStringTable().clientIpAddress()).append(": ").append(this.getClient().getAddress()).append("\n");
        stringBuilder.append("                </p>\n");
        stringBuilder.append("                <p>\n");
        stringBuilder.append("                    ").append(this.getClient().getStringTable().clientApiPort()).append(": ").append(this.getClient().getApiPort()).append("\n");
        stringBuilder.append("                </p>\n");
        stringBuilder.append("                <p>\n");
        stringBuilder.append("                    ").append(this.getClient().getStringTable().clientUiPort()).append(": ").append(this.getClient().getUiPort()).append("\n");
        stringBuilder.append("                </p>\n");
        String content = stringBuilder.toString();

        String pageContent = PageGenerator.buildPage("Ripple Client - " + this.getClient().getStringTable().home()
                , this.getClient().getStringTable().home(), content, this.getClient().getStringTable());

        response.setContentType("text/html;charset=UTF-8");
        response.setStatus(HttpStatus.OK_200);
        response.getWriter().println(pageContent);
    }
}
