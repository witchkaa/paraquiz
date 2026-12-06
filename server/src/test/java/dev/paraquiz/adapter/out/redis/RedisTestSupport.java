package dev.paraquiz.adapter.out.redis;

import com.redis.testcontainers.RedisContainer;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared plumbing for the Redis adapter tests. Each test class owns one container (static field), and each simulated
 * server instance gets its own {@link Connection} so that "two instances" really means two independent clients.
 */
public final class RedisTestSupport {

    public static final DockerImageName IMAGE = DockerImageName.parse("redis:8-alpine");

    private RedisTestSupport() {}

    public static RedisContainer container() {
        return new RedisContainer(IMAGE);
    }

    /** An independent Lettuce client; close it to simulate the instance going away. */
    public record Connection(LettuceConnectionFactory factory, StringRedisTemplate template) implements AutoCloseable {

        @Override
        public void close() {
            factory.destroy();
        }
    }

    public static Connection connect(RedisContainer redis) {
        var factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration(redis.getRedisHost(), redis.getRedisPort()));
        factory.afterPropertiesSet();
        factory.start();
        var template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
        return new Connection(factory, template);
    }

    public static void flushAll(Connection connection) {
        connection.template().execute(
                (org.springframework.data.redis.core.RedisCallback<Void>) c -> {
                    c.serverCommands().flushAll();
                    return null;
                });
    }
}
