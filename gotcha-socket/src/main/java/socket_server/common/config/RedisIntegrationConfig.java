package socket_server.common.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import gotcha_common.exception.CustomException;
import gotcha_common.exception.ExceptionRes;
import gotcha_common.exception.exceptionCode.GlobalExceptionCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.integration.channel.ExecutorChannel;
import org.springframework.integration.config.EnableIntegration;
import org.springframework.integration.core.GenericHandler;
import org.springframework.integration.core.MessageProducer;
import org.springframework.integration.dsl.IntegrationFlow;
import org.springframework.integration.redis.inbound.RedisInboundChannelAdapter;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.support.ErrorMessage;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import socket_server.common.exception.ErrorType;
import socket_server.common.util.JsonSerializer;
import socket_server.domain.chat.handler.ChattingPubSubHandler;
import socket_server.domain.friend.handler.FriendPubSubHandler;
import socket_server.domain.game.handler.GamePubSubHandler;
import socket_server.domain.lobby.handler.LobbyPubSubHandler;
import socket_server.domain.room.handler.RoomPubSubHandler;

import static socket_server.common.constants.WebSocketConstants.*;

@Slf4j
@Configuration
@EnableIntegration
public class RedisIntegrationConfig {
    private final String REDIS_MESSAGE_SOURCE = "redis_messageSource";
    ObjectMapper objectMapper = new ObjectMapper();
    private final RoomPubSubHandler roomHandler;
    private final GamePubSubHandler gamePubSubHandler;
    private final LobbyPubSubHandler lobbyPubSubHandler;
    private final FriendPubSubHandler friendPubSubHandler;
    private final ChattingPubSubHandler chattingPubSubHandler;

    public RedisIntegrationConfig(RoomPubSubHandler roomHandler, GamePubSubHandler gamePubSubHandler, LobbyPubSubHandler lobbyPubSubHandler, FriendPubSubHandler friendPubSubHandler, ChattingPubSubHandler chattingPubSubHandler) {
        this.roomHandler = roomHandler;
        this.gamePubSubHandler = gamePubSubHandler;
        this.lobbyPubSubHandler = lobbyPubSubHandler;
        this.friendPubSubHandler = friendPubSubHandler;
        this.chattingPubSubHandler = chattingPubSubHandler;
    }

    @Bean("redisExecutor")
    public TaskExecutor redisExecutor() {
        ThreadPoolTaskExecutor exec = new ThreadPoolTaskExecutor();
        exec.setCorePoolSize(20);
        exec.setMaxPoolSize(200);
        exec.setQueueCapacity(1000);
        exec.setThreadNamePrefix("redis-exec-");
        exec.initialize();
        return exec;
    }

    @Bean("broadcastExecutor")
    public TaskExecutor broadcastExecutor() {
        ThreadPoolTaskExecutor exec = new ThreadPoolTaskExecutor();
        exec.setCorePoolSize(10);
        exec.setMaxPoolSize(50);
        exec.setQueueCapacity(500);
        exec.setThreadNamePrefix("broadcast-exec-");
        exec.initialize();
        return exec;
    }

    // Channels
    @Bean
    public MessageChannel redisInputChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageChannel roomMessageChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageChannel unknownMessageChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageChannel redisErrorChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageChannel chatMessageChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageChannel gameMessageChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageChannel lobbyMessageChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageChannel friendMessageChannel(@Qualifier("redisExecutor") TaskExecutor exec) {
        return new ExecutorChannel(exec);
    }

    @Bean
    public MessageProducer redisInboundAdapter(RedisConnectionFactory cf) {
        RedisInboundChannelAdapter adapter = new RedisInboundChannelAdapter(cf);
        adapter.setTopicPatterns(
                // 채팅
                CHAT_ALL_CHANNEL,                     // /sub/chat/all
                CHAT_PRIVATE_CHANNEL + "*",          // /sub/chat/private/*
                CHAT_ROOM_CHANNEL + "*",             // /sub/chat/room/*

                // 대기방
                ROOM_PREFIX + "*",

                // 게임
                GAME_PREFIX + "*",                   // /sub/game/*

                //로비
                LOBBY_JOIN_CHANNEL + "*",         //sub/lobby/join/ + roomId
                LOBBY_ROOM_CREATE_CHANNEL + "*",  //sub/lobby/create/ + uuid
                LOBBY_ROOM_LIST_EVENT + "*",       //sub/lobby/list/event

                //친구
                FRIEND_PREFIX + "*"
        );
        adapter.setSerializer(new Jackson2JsonRedisSerializer<>(Object.class));
        adapter.setOutputChannel(redisInputChannel(redisExecutor()));
        adapter.setErrorChannel(redisErrorChannel(redisExecutor()));
        return adapter;
    }

    @Bean
    public IntegrationFlow redisRoutingFlow() {
        return IntegrationFlow.from("redisInputChannel")
                // 비동기 채널(ExecutorChannel) 뒤 핸들러 예외도 redisErrorChannel로 가도록 헤더에 지정
                .enrichHeaders(h -> h.errorChannel("redisErrorChannel"))
                .route(Message.class, msg -> {
                    String topic = (String) msg.getHeaders().get(REDIS_MESSAGE_SOURCE);
                    if (topic.startsWith(GAME_PREFIX)) return "gameMessageChannel";
                    if (topic.startsWith(CHAT_PREFIX)) return "chatMessageChannel";
                    if (topic.startsWith(ROOM_PREFIX)) return "roomMessageChannel";
                    if (topic.startsWith(LOBBY_PREFIX)) return "lobbyMessageChannel";
                    if (topic.startsWith(FRIEND_PREFIX)) return "friendMessageChannel";
                    return "unknownMessageChannel";
                })
                .get();
    }

    @Bean
    public IntegrationFlow chatMessageFlow(JsonSerializer jsonSerializer) {
        return IntegrationFlow.from("chatMessageChannel")
                .handle((msg, headers) -> {
                    RedisMessage redisMessage = jsonSerializer.deserialize(msg, RedisMessage.class, ErrorType.CHAT);
                    log.info("💬 [채팅 메시지] topic={}, user={}, payload={}",
                            redisMessage.topic(), redisMessage.userId(), redisMessage.payload());
                    chattingPubSubHandler.onMessage(redisMessage.topic(), redisMessage);
                    return null;
                }).get();
    }

    @Bean
    public IntegrationFlow roomMessageFlow(JsonSerializer jsonSerializer) {
        return IntegrationFlow.from("roomMessageChannel")
                .handle((msg, headers) -> {
                    RedisMessage redisMessage = jsonSerializer.deserialize(msg, RedisMessage.class, ErrorType.ROOM);
                    log.info("📦 [방 메시지] topic={}, user={}, payload={}",
                            redisMessage.topic(), redisMessage.userId(), redisMessage.payload());
                    roomHandler.onMessage(redisMessage.topic(), redisMessage);
                    return null;
                }).get();
    }

    @Bean
    public IntegrationFlow gameMessageFlow(JsonSerializer jsonSerializer) {
        return IntegrationFlow.from("gameMessageChannel")
                .handle((msg, headers) -> {
                    RedisMessage redisMessage = jsonSerializer.deserialize(msg, RedisMessage.class, ErrorType.GAME);
                    log.info("🎮 [게임 메시지] topic={}, user={}, payload={}",
                            redisMessage.topic(), redisMessage.userId(), redisMessage.payload());
                    gamePubSubHandler.onMessage(redisMessage.topic(), redisMessage);
                    return null;
                }).get();
    }

    @Bean
    public IntegrationFlow lobbyMessageFlow(JsonSerializer jsonSerializer) {
        return IntegrationFlow.from("lobbyMessageChannel")
                .handle((msg, headers) -> {
                    RedisMessage redisMessage = jsonSerializer.deserialize(msg, RedisMessage.class, ErrorType.LOBBY);
                    log.info("📚 [로비 메시지] topic={}, user={}, payload={}",
                            redisMessage.topic(), redisMessage.userId(), redisMessage.payload());
                    lobbyPubSubHandler.onMessage(redisMessage.topic(), redisMessage);
                    return null;
                }).get();
    }

    @Bean
    public IntegrationFlow friendMessageFlow(JsonSerializer jsonSerializer) {
        return IntegrationFlow.from("friendMessageChannel")
                .handle((msg, headers) -> {
                    RedisMessage redisMessage = jsonSerializer.deserialize(msg, RedisMessage.class, ErrorType.FRIEND);
                    log.info("👯 [친구 메시지] topic={}, user={}, payload={}",
                            redisMessage.topic(), redisMessage.userId(), redisMessage.payload());
                    friendPubSubHandler.onMessage(redisMessage.topic(), redisMessage);
                    return null;
                }).get();
    }

    @Bean
    public IntegrationFlow unknownMessageFlow() {
        return IntegrationFlow.from("unknownMessageChannel")
                .handle((GenericHandler<Object>) (payload, headers) -> {
                    log.warn("❓ [알 수 없는 메시지] payload={}, headers={}", payload, headers);
                    return null;
                }).get();
    }


    @Bean
    public IntegrationFlow redisErrorFlow(SimpMessagingTemplate template) {
        return IntegrationFlow.from("redisErrorChannel")
                .handle((GenericHandler<Object>) (payload, headers) -> {
                    log.debug("❗ redisErrorFlow triggered. Payload type: {}, Headers: {}", payload.getClass(), headers);

                    Throwable t;
                    if (payload instanceof ErrorMessage em) {
                        t = em.getPayload();
                    } else if (payload instanceof Throwable th) {
                        t = th;
                    } else {
                        return null;
                    }

                    try {
                        // 원본 메시지(payload)에서 수신자 userId를 꺼낸다
                        String userId = null;
                        if (t instanceof org.springframework.messaging.MessagingException me && me.getFailedMessage() != null) {
                            RedisMessage original = objectMapper.convertValue(me.getFailedMessage().getPayload(), RedisMessage.class);
                            userId = original.userId();
                        }
                        Throwable cause = (t.getCause() != null) ? t.getCause() : t;
                        if (userId != null) {
                            ExceptionRes dto = (cause instanceof CustomException ce) ? ExceptionRes.from(ce.getExceptionCode())
                                    : (cause instanceof socket_server.common.exception.SocketCustomException se) ? ExceptionRes.from(se.getExceptionCode())
                                    : ExceptionRes.from(GlobalExceptionCode.INTERNAL_SERVER_ERROR);
                            template.convertAndSend(ERROR_CHANNEL_PREFIX+ERROR_DEFAULT_CHANEL+userId, dto);
                            log.debug("🚨 에러 메시지 전송 완료 → /user/queue/errors/{}", userId);
                        } else {
                            log.warn("❌ [redisErrorFlow] userId 추출 실패. 메시지 내용: {}", t.getMessage());
                        }
                    } catch (Exception e) {
                        log.error("❌ [redisErrorFlow] RedisMessage 역직렬화 실패", e);
                    }

                    return null;
                })
                .get();
    }
}
