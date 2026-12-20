package socket_server.repro;

import gotcha_common.exception.exceptionCode.GlobalExceptionCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration;
import org.springframework.boot.autoconfigure.integration.IntegrationAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import socket_server.common.config.RedisIntegrationConfig;
import socket_server.common.exception.ErrorType;
import socket_server.common.exception.SocketCustomException;
import socket_server.common.util.JsonSerializer;
import socket_server.domain.chat.handler.ChattingPubSubHandler;
import socket_server.domain.friend.handler.FriendPubSubHandler;
import socket_server.domain.game.handler.GamePubSubHandler;
import socket_server.domain.lobby.handler.LobbyPubSubHandler;
import socket_server.domain.room.handler.RoomPubSubHandler;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 실제 RedisIntegrationConfig를 띄우고, Redis Pub/Sub 리스너(로비 핸들러)에서 예외가 났을 때
 * 해당 사용자의 오류 destination(/user/queue/errors/{userId})으로 전달되는지 확인한다.
 * 필요: localhost:6390 에 Redis
 */
@SpringBootTest(classes = {RedisIntegrationConfig.class, JsonSerializer.class},
        properties = {"spring.data.redis.host=localhost", "spring.data.redis.port=6390", "spring.data.redis.password="})
@ImportAutoConfiguration({RedisAutoConfiguration.class, JacksonAutoConfiguration.class, IntegrationAutoConfiguration.class})
class RedisErrorFlowReproTest {

    @MockitoBean RoomPubSubHandler roomPubSubHandler;
    @MockitoBean GamePubSubHandler gamePubSubHandler;
    @MockitoBean LobbyPubSubHandler lobbyPubSubHandler;
    @MockitoBean FriendPubSubHandler friendPubSubHandler;
    @MockitoBean ChattingPubSubHandler chattingPubSubHandler;
    @MockitoBean SimpMessagingTemplate messagingTemplate;

    @Autowired StringRedisTemplate redis;

    @Test
    void 리스너_예외가_사용자_오류_destination으로_전달되는가() throws Exception {
        doThrow(new SocketCustomException(ErrorType.LOBBY, GlobalExceptionCode.INVALID_MESSAGE_FORMAT))
                .when(lobbyPubSubHandler).onMessage(anyString(), any());

        Thread.sleep(1000); // 구독 준비
        redis.convertAndSend("/sub/lobby/create/user-123",
                "{\"userId\":\"user-123\",\"topic\":\"/sub/lobby/create/user-123\",\"payload\":\"{}\"}");

        verify(lobbyPubSubHandler, timeout(3000)).onMessage(anyString(), any()); // 핸들러까지 도달
        Thread.sleep(1500);
        System.out.println("### convertAndSend 호출: " + mockingDetails(messagingTemplate).getInvocations());
        var captor = org.mockito.ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate).convertAndSend(eq("/user/queue/errors/user-123"), captor.capture());
        System.out.println("### 전달된 오류: " + captor.getValue());
    }
}
