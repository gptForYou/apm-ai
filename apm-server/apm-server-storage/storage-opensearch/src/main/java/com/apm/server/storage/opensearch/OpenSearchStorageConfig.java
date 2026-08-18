package com.apm.server.storage.opensearch;

import com.apm.server.storage.spi.JvmMetricStorage;
import com.apm.server.storage.spi.LogStorage;
import com.apm.server.storage.spi.TraceStorage;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * OpenSearch 存储配置 —— 仅当 {@code apm.storage.type=opensearch} 时激活。
 * <p>
 * 未激活时本配置及其中引用的 OpenSearch 类完全不被加载，H2/MySQL 部署不受影响。
 * 注意：opensearch-java 需要 JDK 11+，opensearch 模式请用 JDK 11+/17/21 启动 server。
 */
@Configuration
@ConditionalOnProperty(name = "apm.storage.type", havingValue = "opensearch")
@EnableConfigurationProperties(OpenSearchProperties.class)
public class OpenSearchStorageConfig {

    @Bean
    public OpenSearchClient openSearchClient(OpenSearchProperties props) {
        return OpenSearchClientFactory.create(props);
    }

    @Bean
    public OpenSearchSupport openSearchSupport(OpenSearchClient client, OpenSearchProperties props) {
        return new OpenSearchSupport(client, props);
    }

    @Bean
    public TraceStorage openSearchTraceStorage(OpenSearchClient client, OpenSearchProperties props,
                                               OpenSearchSupport support) {
        OpenSearchTraceStorage storage = new OpenSearchTraceStorage(client, props, support);
        storage.init();
        return storage;
    }

    @Bean
    public LogStorage openSearchLogStorage(OpenSearchClient client, OpenSearchProperties props,
                                           OpenSearchSupport support) {
        OpenSearchLogStorage storage = new OpenSearchLogStorage(client, props, support);
        storage.init();
        return storage;
    }

    @Bean
    public JvmMetricStorage openSearchJvmMetricStorage(OpenSearchClient client, OpenSearchProperties props,
                                                       OpenSearchSupport support) {
        OpenSearchJvmMetricStorage storage = new OpenSearchJvmMetricStorage(client, props, support);
        storage.init();
        return storage;
    }
}
