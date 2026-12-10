package com.moyu.reader;

import javax.swing.ImageIcon;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 知乎的方括号表情：[捂脸]、[doge]、[飙泪笑]、[酷]……
 *
 * <p>v4 接口在评论 / 正文里只返回纯文本占位符，网页端靠前端常量把占位符换成小图。
 * 这张表取自知乎网页端静态资源里的官方表情配置（static_image_url + placeholder），
 * 83 个占位符，图片都是 66×66 的 PNG，放在公开 CDN 上、带知乎 Referer 即可下载。</p>
 *
 * <p>注意 [配图] / [图片] / [语音] 是附件标记，不在这张表里，不会被误认成表情。</p>
 */
public final class ZhihuEmoji {

    /** 一处表情在文本里的位置；icon 由后台线程下载后填入，未就绪时保留原文字。 */
    public static final class Mark {
        public final int start;
        public final int end;
        public final String label;
        public final String url;
        public volatile ImageIcon icon;

        Mark(int start, int end, String label, String url) {
            this.start = start;
            this.end = end;
            this.label = label;
            this.url = url;
        }
    }

    private static final Pattern TOKEN = Pattern.compile("\\[[^\\[\\]\\n]{1,12}\\]");
    private static final Map<String, String> URLS = new HashMap<String, String>();

    static {
        put("[感谢]", "https://pic1.zhimg.com/v2-694cac2ec9f3c63f774e723f77d8c840.png");
        put("[哇]", "https://picx.zhimg.com/v2-6a766571a6d6d3a4d8d16f433e5b284c.png");
        put("[打招呼]", "https://picx.zhimg.com/v2-95c560d0c9c0491f6ef404cc010878fc.png");
        put("[握手]", "https://pic2.zhimg.com/v2-f5aa165e86b5c9ed3b7bee821da59365.png");
        put("[放平心态]", "https://picx.zhimg.com/v2-43971c41eb303aae4bf1ea2b42411125.png");
        put("[知乎益蜂]", "https://pica.zhimg.com/v2-11d9b8b6edaae71e992f95007c777446.png");
        put("[百分百赞]", "https://picx.zhimg.com/v2-27521d5ba23dfc1ea58fd9ebb220e304.png");
        put("[为爱发乎]", "https://pic1.zhimg.com/v2-609b1f168acfa22d59fa09d3cb0846ee.png");
        put("[脑爆]", "https://pica.zhimg.com/v2-b6f53e9726998343e7713f564a422575.png");
        put("[跪了]", "https://picx.zhimg.com/v2-5f98ae37d404af62333f0d94a278903c.png");
        put("[暗中学习]", "https://pica.zhimg.com/v2-5dc88b4f8cbc58d7597e2134a384e392.png");
        put("[匿了]", "https://pic1.zhimg.com/v2-c1e799b8357888525ec45793e8270306.png");
        put("[谢邀]", "https://pic2.zhimg.com/v2-6fe2283baa639ae1d7c024487f1d68c7.png");
        put("[赞同]", "https://pic2.zhimg.com/v2-419a1a3ed02b7cfadc20af558aabc897.png");
        put("[蹲]", "https://pic4.zhimg.com/v2-66e5de3da039ac969d3b9d4dc5ef3536.png");
        put("[爱]", "https://pic1.zhimg.com/v2-0942128ebfe78f000e84339fbb745611.png");
        put("[耶]", "https://pic2.zhimg.com/v2-f3b3b8756af8b42bd3cb534cbfdbe741.png");
        put("[惊喜]", "https://pic1.zhimg.com/v2-5c9b7521eb16507c9d2f747f3a32a813.png");
        put("[思考]", "https://pic4.zhimg.com/v2-bffb2bf11422c5ef7d8949788114c2ab.png");
        put("[酷]", "https://pic4.zhimg.com/v2-c96dd18b15beb196b2daba95d26d9b1c.png");
        put("[丞相]", "https://picx.zhimg.com/v2-486e80773877135b29a25470a197b55d.png");
        put("[大笑]", "https://pic1.zhimg.com/v2-3ac403672728e5e91f5b2d3c095e415a.png");
        put("[微笑]", "https://pic1.zhimg.com/v2-3700cc07f14a49c6db94a82e989d4548.png");
        put("[捂脸]", "https://pic1.zhimg.com/v2-b62e608e405aeb33cd52830218f561ea.png");
        put("[捂嘴]", "https://pic4.zhimg.com/v2-0e26b4bbbd86a0b74543d7898fab9f6a.png");
        put("[飙泪笑]", "https://pic4.zhimg.com/v2-3bb879be3497db9051c1953cdf98def6.png");
        put("[害羞]", "https://pic4.zhimg.com/v2-52f8c87376792e927b6cf0896b726f06.png");
        put("[可怜]", "https://pic1.zhimg.com/v2-aa15ce4a2bfe1ca54c8bb6cc3ea6627b.png");
        put("[我吗]", "https://picx.zhimg.com/v2-f1390e8bd832c821e1b88da4d163f7f3.png");
        put("[好奇]", "https://pic2.zhimg.com/v2-72b9696632f66e05faaca12f1f1e614b.png");
        put("[流泪]", "https://pic4.zhimg.com/v2-dd613c7c81599bcc3085fc855c752950.png");
        put("[大哭]", "https://pic1.zhimg.com/v2-41f74f3795489083630fa29fde6c1c4d.png");
        put("[生气]", "https://pic4.zhimg.com/v2-6a976b21fd50b9535ab3e5b17c17adc7.png");
        put("[惊讶]", "https://pic4.zhimg.com/v2-0d9811a7961c96d84ee6946692a37469.png");
        put("[调皮]", "https://pic1.zhimg.com/v2-76c864a7fd5ddc110965657078812811.png");
        put("[衰]", "https://pic1.zhimg.com/v2-d6d4d1689c2ce59e710aa40ab81c8f10.png");
        put("[发呆]", "https://pic2.zhimg.com/v2-7f09d05d34f03eab99e820014c393070.png");
        put("[机智]", "https://pic1.zhimg.com/v2-4e025a75f219cf79f6d1fda7726e297f.png");
        put("[嘘]", "https://pic4.zhimg.com/v2-f80e1dc872d68d4f0b9ac76e8525d402.png");
        put("[尴尬]", "https://pic3.zhimg.com/v2-b779f7eb3eac05cce39cc33e12774890.png");
        put("[鼠了]", "https://pic1.zhimg.com/v2-a33882dedf8a9ce493b9fc430bc011a0.png");
        put("[小情绪]", "https://pic1.zhimg.com/v2-c65aaaa25730c59f5097aca04e606d88.png");
        put("[为难]", "https://pic1.zhimg.com/v2-132ab52908934f6c3cd9166e51b99f47.png");
        put("[吃瓜]", "https://pic4.zhimg.com/v2-74ecc4b114fce67b6b42b7f602c3b1d6.png");
        put("[语塞]", "https://pic2.zhimg.com/v2-58e3ec448b58054fde642914ebb850f9.png");
        put("[看看你]", "https://pic3.zhimg.com/v2-4e4870fc6e57bb76e7e5924375cb20b6.png");
        put("[撇嘴]", "https://pic2.zhimg.com/v2-1043b00a7b5776e2e6e1b0af2ab7445d.png");
        put("[魔性笑]", "https://pic2.zhimg.com/v2-e6270881e74c90fc01994e8cd072bd3a.png");
        put("[潜水]", "https://pic1.zhimg.com/v2-99bb6a605b136b95e442f5b69efa2ccc.png");
        put("[口罩]", "https://pic4.zhimg.com/v2-6551348276afd1eaf836551b93a94636.png");
        put("[开心]", "https://pic2.zhimg.com/v2-c99cdc3629ff004f83ff44a952e5b716.png");
        put("[笑哭]", "https://pic4.zhimg.com/v2-ca0015e8ed8462cfce839fba518df585.png");
        put("[白眼]", "https://pic2.zhimg.com/v2-d4f78d92922632516769d3f2ce055324.png");
        put("[红心]", "https://pic2.zhimg.com/v2-9ab384e3947547851cb45765e6fc1ea8.png");
        put("[柠檬]", "https://pic4.zhimg.com/v2-a8f46a21217d58d2b4cdabc4568fde15.png");
        put("[拜托]", "https://pic2.zhimg.com/v2-3e36d546a9454c8964fbc218f0db1ff8.png");
        put("[赞]", "https://pic1.zhimg.com/v2-c71427010ca7866f9b08c37ec20672e0.png");
        put("[发火]", "https://pic1.zhimg.com/v2-d5c0ed511a09bf5ceb633387178e0d30.png");
        put("[不抬杠]", "https://pic4.zhimg.com/v2-395d272d5635143119b1dbc0b51e05e4.png");
        put("[种草]", "https://pic2.zhimg.com/v2-cb191a92f1296e33308b2aa16f61bfb9.png");
        put("[抱抱]", "https://pic2.zhimg.com/v2-b2e3fa9e0b6f431bd18d4a9d5d3c6596.png");
        put("[doge]", "https://pic4.zhimg.com/v2-501ff2e1fb7cf3f9326ec5348dc8d84f.png");
        put("[666]", "https://pic3.zhimg.com/v2-35808905e85664eda2125a334fc7dff8.png");
        put("[闭嘴]", "https://pic1.zhimg.com/v2-1b6c8a81fe19f2ceda77241733aadf8b.png");
        put("[吃瓜中]", "https://pic1.zhimg.com/v2-36ee7432e619319d858b202015a80d3f.png");
        put("[打脸]", "https://pic4.zhimg.com/v2-bb0c68fefe47605ebc91c55b7f0a167d.png");
        put("[哈士奇]", "https://pic1.zhimg.com/v2-ffb16dd9ff04470d4efc37130ec82542.png");
        put("[加油]", "https://pic1.zhimg.com/v2-13d3fcb823a2d323704cd74e48260627.png");
        put("[纠结]", "https://pic1.zhimg.com/v2-57502a494dceb07009c68de3f98f7c73.png");
        put("[哭]", "https://pic2.zhimg.com/v2-5507bf46889ec156eb781f60859ae415.png");
        put("[流口水]", "https://pic2.zhimg.com/v2-43496a438dbde374d53c3e09dafde6c8.png");
        put("[社会人]", "https://pic2.zhimg.com/v2-43496a438dbde374d53c3e09dafde6c8.png");
        put("[生气了]", "https://pic2.zhimg.com/v2-76230e3ed1edcc8d3cb7047a5b78ba0e.png");
        put("[思考中]", "https://pic1.zhimg.com/v2-9de57d1821502441814913e963f502c7.png");
        put("[酸了]", "https://pic1.zhimg.com/v2-d53a13cbc6dac54eb406b47652fc66b8.png");
        put("[偷看]", "https://pic1.zhimg.com/v2-a31cd513ddc2b487587805d17629d570.png");
        put("[头秃]", "https://pic2.zhimg.com/v2-0e52bbdc84106d8a64edd043b53e8775.png");
        put("[吐血]", "https://pic1.zhimg.com/v2-e9df774ecb65c03f359eadff6872ce02.png");
        put("[旺柴]", "https://pic4.zhimg.com/v2-56873671e39c80904f745a895d93d0b8.png");
        put("[学到了]", "https://pic4.zhimg.com/v2-0b0cabfad4695a46347ea494034b2c9c.png");
        put("[疑问]", "https://pic4.zhimg.com/v2-57d961f9da6b0601c0f48686cbc848aa.png");
        put("[晕]", "https://pic4.zhimg.com/v2-34af8e9abc783c171bb47496a7773e89.png");
        put("[裂开]", "https://pic1.zhimg.com/v2-5533319c4f5740bd45897429c1ad3553.png");
    }

    private static void put(String placeholder, String url) {
        URLS.put(placeholder, url);
    }

    /** 找一段文字里所有可显示的表情，返回它们在原文中的字符区间。 */
    public static List<Mark> marks(String text) {
        if (text == null || text.indexOf('[') < 0) {
            return Collections.emptyList();
        }
        List<Mark> out = new ArrayList<Mark>();
        Matcher m = TOKEN.matcher(text);
        while (m.find()) {
            String url = URLS.get(m.group());
            if (url != null) {
                out.add(new Mark(m.start(), m.end(), m.group(), url));
            }
        }
        return out;
    }
}
