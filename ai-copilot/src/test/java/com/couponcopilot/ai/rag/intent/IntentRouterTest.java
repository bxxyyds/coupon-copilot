package com.couponcopilot.ai.rag.intent;

import com.couponcopilot.ai.llm.ChatMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class IntentRouterTest {

    private final IntentRouter router = new IntentRouter();

    @Test
    void shouldRouteRuleAndErrorCodeQuestionsToQa() {
        assertThat(router.route("满减券和折扣券可以在同一笔订单里叠加使用吗？", List.of())).isEqualTo(ChatIntent.QA);
        assertThat(router.route("领券接口返回错误码 B000201 是什么意思？商家侧怎么处理？", List.of())).isEqualTo(ChatIntent.QA);
        assertThat(router.route("建一张满 100 减 120 的满减券可以创建成功吗？会报什么错？", List.of())).isEqualTo(ChatIntent.QA);
        assertThat(router.route("系统里错误码 B000999 代表什么意思？", List.of())).isEqualTo(ChatIntent.QA);
        assertThat(router.route("那它退款后会退回卡包吗？", List.of(
                ChatMessage.user("满减券规则是什么？"),
                ChatMessage.assistant("门槛必须大于减免额。")
        ))).isEqualTo(ChatIntent.QA);
    }

    @Test
    void shouldRouteBusinessOperationsAndMultiTurnParamSupplementsToAction() {
        assertThat(router.route("帮我查一下店铺里库存低于 100 的优惠券有哪些", List.of())).isEqualTo(ChatIntent.ACTION);
        assertThat(router.route("我购物车有两件商品一共 260 元，帮我算算用卡包里哪张券最省钱", List.of())).isEqualTo(ChatIntent.ACTION);
        assertThat(router.route("帮我建一张满 100 减 99 的优惠券", List.of())).isEqualTo(ChatIntent.ACTION);
        assertThat(router.route("给模板 2132405465335664641 增发 500 张库存", List.of())).isEqualTo(ChatIntent.ACTION);

        // 多轮补参短回复（防止误判成 CHAT 丢失写工具）
        assertThat(router.route("500", List.of(
                ChatMessage.user("帮我给活动券补库存"),
                ChatMessage.assistant("请问需要补多少张库存？")
        ))).isEqualTo(ChatIntent.ACTION);
    }

    @Test
    void shouldRouteGreetingsToChat() {
        assertThat(router.route("你好，请简单介绍一下你能帮我做什么？", List.of())).isEqualTo(ChatIntent.CHAT);
        assertThat(router.route("谢谢", List.of())).isEqualTo(ChatIntent.CHAT);
    }
}
