package com.centsible.app.chat;

import com.centsible.tools.FinanceTools;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ChatWiringTest {

    private final ChatConfig config = new ChatConfig();
    private final FinanceTools tools = mock(FinanceTools.class);
    private final com.centsible.tools.DealsTools deals = mock(com.centsible.tools.DealsTools.class);

    @Test
    void withoutAChatModelTheGatewayIsUnavailable() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();

        assertThat(config.chatGateway(beans.getBeanProvider(ChatModel.class), tools, deals).supervisor()).isEmpty();
    }

    @Test
    void withOneChatModelTheGatewayHasASupervisor() {
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("chatModel", new ScriptedModel());

        assertThat(config.chatGateway(beans.getBeanProvider(ChatModel.class), tools, deals).supervisor()).isPresent();
    }

    @Test
    void chunksSplitAtSpacesAndJoinBackToTheVerifiedText() {
        String text = "Your food budget for September has ₹1,250.00 remaining of ₹9,000.00.";

        var chunks = ChatStreamService.chunks(text, 16);

        assertThat(String.join("", chunks)).isEqualTo(text);
        assertThat(chunks).hasSizeGreaterThan(3).allSatisfy(c -> assertThat(c.length()).isLessThanOrEqualTo(16));
        assertThat(ChatStreamService.chunks("", 16)).isEmpty();
    }
}
