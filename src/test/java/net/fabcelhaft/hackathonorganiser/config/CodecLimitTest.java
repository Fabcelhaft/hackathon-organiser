package net.fabcelhaft.hackathonorganiser.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.http.codec.autoconfigure.CodecsAutoConfiguration;
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.codec.DecoderHttpMessageReader;
import org.springframework.http.codec.ServerCodecConfigurer;
import org.springframework.core.codec.AbstractDataBufferDecoder;
import org.springframework.util.unit.DataSize;

/**
 * Guards the WebFlux codec in-memory limit. The Spring Boot 3 property {@code spring.codec.*} was
 * renamed to {@code spring.http.codecs.*} in Boot 4; the old name is silently ignored, which would
 * leave the 256 KB default in force and reject 5-10 MB uploads before the service validates them.
 *
 * <p>Loads the real {@code src/main/resources/application.yml} (the test classpath one replaces it)
 * and checks the limit on the actually configured codecs. Needs no database.
 */
class CodecLimitTest {

    private static final DataSize EXPECTED = DataSize.ofMegabytes(11);

    private final ReactiveWebApplicationContextRunner runner = new ReactiveWebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(CodecsAutoConfiguration.class))
            .withInitializer(ctx -> {
                try {
                    var sources = new YamlPropertySourceLoader().load("main",
                            new FileSystemResource(Path.of("src/main/resources/application.yml")));
                    sources.forEach(ctx.getEnvironment().getPropertySources()::addLast);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });

    @Test
    void mainApplicationYmlRaisesCodecInMemoryLimit() {
        runner.run(ctx -> {
            ServerCodecConfigurer configurer = ServerCodecConfigurer.create();
            ctx.getBeansOfType(org.springframework.boot.http.codec.CodecCustomizer.class).values()
                    .forEach(c -> c.customize(configurer));
            var sizes = configurer.getReaders().stream()
                    .filter(DecoderHttpMessageReader.class::isInstance)
                    .map(r -> ((DecoderHttpMessageReader<?>) r).getDecoder())
                    .filter(AbstractDataBufferDecoder.class::isInstance)
                    .map(d -> ((AbstractDataBufferDecoder<?>) d).getMaxInMemorySize())
                    .toList();
            assertThat(sizes).isNotEmpty().allMatch(s -> s == EXPECTED.toBytes());
        });
    }
}
