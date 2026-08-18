package com.apm.server.storage.opensearch;

import org.apache.http.HttpHost;
import org.apache.http.auth.AuthScope;
import org.apache.http.auth.UsernamePasswordCredentials;
import org.apache.http.client.CredentialsProvider;
import org.apache.http.impl.client.BasicCredentialsProvider;
import org.opensearch.client.RestClient;
import org.opensearch.client.RestClientBuilder;
import org.opensearch.client.json.jackson.JacksonJsonpMapper;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.transport.rest_client.RestClientTransport;

/**
 * OpenSearch 客户端工厂 —— 基于官方 opensearch-java（RestClientTransport）。
 * <p>
 * 注意：opensearch-java 要求 JDK 11+，server 需以 JDK 11+/17/21 启动本模式。
 */
public final class OpenSearchClientFactory {

    private OpenSearchClientFactory() {
    }

    public static OpenSearchClient create(OpenSearchProperties props) {
        HttpHost[] hosts = new HttpHost[props.getUris().size()];
        for (int i = 0; i < props.getUris().size(); i++) {
            hosts[i] = HttpHost.create(props.getUris().get(i));
        }
        RestClientBuilder builder = RestClient.builder(hosts);
        if (props.getUsername() != null && !props.getUsername().isEmpty()) {
            final CredentialsProvider credentialsProvider = new BasicCredentialsProvider();
            credentialsProvider.setCredentials(AuthScope.ANY,
                    new UsernamePasswordCredentials(props.getUsername(), props.getPassword()));
            builder.setHttpClientConfigCallback(cb -> cb.setDefaultCredentialsProvider(credentialsProvider));
        }
        return new OpenSearchClient(new RestClientTransport(builder.build(), new JacksonJsonpMapper()));
    }
}