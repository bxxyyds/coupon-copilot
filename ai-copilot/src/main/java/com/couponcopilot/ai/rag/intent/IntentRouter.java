package com.couponcopilot.ai.rag.intent;

import com.couponcopilot.ai.llm.ChatMessage;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 轻量零延迟意图粗分流器（CHAT / QA / ACTION）：
 * - 规则与错误码问答走 QA，避免携带工具 Schema 造成噪音与误调；
 * - 业务查询与写操作（含多轮补参短回复）走 ACTION，避免不必要的向量检索；
 * - 问候与功能介绍走 CHAT，快速直接响应。
 */
@Component
public class IntentRouter {

    private static final Pattern ERROR_CODE_PATTERN = Pattern.compile("(?i)\\b[ABC]\\d{6}\\b");
    private static final Pattern SHORT_PARAM_REPLY_PATTERN = Pattern.compile("^[0-9]+(\\.[0-9]+)?\\s*(张|元|折|个|天|分钟|小时)?$");

    private static final List<String> CHAT_KEYWORDS = List.of(
            "你好", "您好", "嗨", "hello", "hi", "在吗", "谢谢", "感谢",
            "你是谁", "你能帮我做什么", "你能做什么", "介绍一下", "怎么用"
    );

    private static final List<String> STRONG_ACTION_KEYWORDS = List.of(
            "查一下", "查下", "查看我", "帮我查", "查询所有", "列出", "有哪些券", "低库存",
            "我的卡包", "查卡包", "看卡包", "购物车", "帮我算", "算一下", "算算", "最省钱",
            "帮我建", "帮我创建", "创建一张", "建一张", "新建一张", "发一张",
            "补库存", "增发", "补货", "加库存", "补 500", "补500", "补 100", "补100",
            "下线模板", "紧急下线模板", "帮我下线", "把模板", "领一张", "帮我领", "立即领券", "抢一张"
    );

    private static final List<String> QA_KEYWORDS = List.of(
            "错误码", "报错", "什么意思", "代表什么", "原因", "怎么处理", "排查", "排障",
            "叠加", "互斥", "规则", "合法范围", "怎么算", "怎么处理", "如何处理",
            "有效期", "过期", "退款", "退回", "复活", "顺延", "收回",
            "确认卡片", "hitl", "人工确认", "超时", "轮次", "记忆", "会话历史",
            "转赠", "提现", "shop_id", "discountrate", "goodscode", "sessionid",
            "雪花", "批量发券", "哪张表", "状态分别", "怎么变", "怎么拦", "拦截",
            "可以创建成功吗", "还能用吗", "还能增发", "会执行两次吗", "支持", "能叠加吗"
    );

    private static final List<String> ACTION_HISTORY_HINTS = List.of(
            "补多少", "增发多少", "库存", "模板", "templateid", "满多少", "减多少",
            "有效期", "发多少张", "确认卡片", "请提供", "请问需要"
    );

    public ChatIntent route(String userMessage, List<ChatMessage> recentHistory) {
        if (!StringUtils.hasText(userMessage)) {
            return ChatIntent.CHAT;
        }
        String text = userMessage.trim();
        String lower = text.toLowerCase(Locale.ROOT);

        // 1. 多轮短补参回复（例如 AI 刚追问“库存补多少？”，用户回答“500”或“500张”）必须走 ACTION
        if (isMultiTurnParamSupplement(text, recentHistory)) {
            return ChatIntent.ACTION;
        }

        boolean hasErrorCode = ERROR_CODE_PATTERN.matcher(text).find();
        boolean hasQaKeyword = containsAny(lower, QA_KEYWORDS);
        boolean hasStrongAction = containsAny(lower, STRONG_ACTION_KEYWORDS);

        // 2. 显式错误码（如 B000201 / A000403 / B000999）直接归为知识排障问答
        if (hasErrorCode) {
            return ChatIntent.QA;
        }

        // 3. 明确规则咨询优先于误触词（例如“建一张满100减120可以创建成功吗？会报什么错？”属于 QA 而非真建券）
        if (hasQaKeyword && isRuleQuestionStyle(lower)) {
            return ChatIntent.QA;
        }

        // 4. 明确业务操作指令（查低库存、试算购物车、建券/增发/下线/领券）走 ACTION
        if (hasStrongAction) {
            return ChatIntent.ACTION;
        }

        // 5. 其余命中知识/规则关键词的走 QA
        if (hasQaKeyword) {
            return ChatIntent.QA;
        }

        // 6. 短寒暄或功能介绍走 CHAT
        if (text.length() <= 30 && containsAny(lower, CHAT_KEYWORDS)) {
            return ChatIntent.CHAT;
        }

        // 7. 结合多轮上下文兜底：若上一轮助手在引导业务操作补参，优先走 ACTION；否则走 QA
        if (hasActionContextInHistory(recentHistory)) {
            return ChatIntent.ACTION;
        }
        return ChatIntent.CHAT;
    }

    private boolean isMultiTurnParamSupplement(String text, List<ChatMessage> recentHistory) {
        if (recentHistory == null || recentHistory.isEmpty()) {
            return false;
        }
        if (SHORT_PARAM_REPLY_PATTERN.matcher(text).matches()) {
            return true;
        }
        return text.length() <= 24 && hasActionContextInHistory(recentHistory)
                && !text.contains("？") && !text.contains("?")
                && !containsAny(text.toLowerCase(Locale.ROOT), QA_KEYWORDS);
    }

    private boolean hasActionContextInHistory(List<ChatMessage> recentHistory) {
        if (recentHistory == null || recentHistory.isEmpty()) {
            return false;
        }
        ChatMessage last = recentHistory.get(recentHistory.size() - 1);
        if (last == null || !StringUtils.hasText(last.getContent())) {
            return false;
        }
        String lastLower = last.getContent().toLowerCase(Locale.ROOT);
        return containsAny(lastLower, ACTION_HISTORY_HINTS);
    }

    private static boolean isRuleQuestionStyle(String lower) {
        return lower.contains("吗")
                || lower.contains("什么")
                || lower.contains("多少")
                || lower.contains("怎么")
                || lower.contains("如何")
                || lower.contains("为何")
                || lower.contains("为什么")
                || lower.contains("能否")
                || lower.contains("是否")
                || lower.contains("哪张表")
                || lower.contains("?")
                || lower.contains("？");
    }

    private static boolean containsAny(String text, List<String> keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) {
                return true;
            }
        }
        return false;
    }
}
