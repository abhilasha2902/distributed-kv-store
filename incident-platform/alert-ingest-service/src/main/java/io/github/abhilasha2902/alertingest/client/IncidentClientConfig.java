package io.github.abhilasha2902.alertingest.client;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class IncidentClientConfig {

    /**
     * A RestClient pre-configured for incident-service: base URL, API key header and timeouts.
     * Without timeouts, a hung downstream service would hold our request threads forever.
     */
    @Bean
    RestClient incidentRestClient(RestClient.Builder builder, IncidentServiceProperties props) {
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(props.connectTimeout());
        requestFactory.setReadTimeout(props.readTimeout());
        return builder
                .baseUrl(props.baseUrl())
                .defaultHeader("X-API-Key", props.apiKey())
                .requestFactory(requestFactory)
                .build();
    }
}
