package ripple.common.helper;

import ripple.common.config.DemoSettings;
import ripple.common.entity.Item;
import java.util.List;

public final class ExistingConfigPicker {
    private ExistingConfigPicker() {}
    public static String render(List<Item> items) {
        StringBuilder h = new StringBuilder("<div class='form-group'><label for='existingConfig'>选择已有配置（自动填写应用和键）</label><select class='form-control' id='existingConfig' onchange=\"var o=this.options[this.selectedIndex];if(o.dataset.app!==undefined){document.getElementById('applicationName').value=o.dataset.app;document.getElementById('key').value=o.dataset.key;}\"><option>请选择已有配置，或在下方自行编辑</option>");
        for (Item item : items) h.append("<option data-app='").append(DemoSettings.escape(item.getApplicationName())).append("' data-key='")
            .append(DemoSettings.escape(item.getKey())).append("'>").append(DemoSettings.escape(item.getApplicationName())).append(" / ").append(DemoSettings.escape(item.getKey())).append("</option>");
        return h.append("</select></div>").toString();
    }
}
