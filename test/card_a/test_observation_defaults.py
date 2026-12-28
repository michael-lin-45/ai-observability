import unittest
if __package__:
    from .observation_defaults import direct_model_environment, observation_environment
else:
    from observation_defaults import direct_model_environment, observation_environment


class ObservationDefaultsTest(unittest.TestCase):
    origin = 'http://127.0.0.1:39118'

    def test_three_signals_and_no_static_credentials(self):
        for role in ('spring', 'jw', 'rag', 'card'):
            settings = observation_environment(role, self.origin, {'OTEL_SERVICE_NAME': 'domain'} if role == 'card' else {})
            for signal in ('TRACES', 'LOGS', 'METRICS'):
                self.assertEqual(settings[f'OTEL_{signal}_EXPORTER'], 'otlp')
            self.assertFalse(any('TOKEN' in key or 'PASSWORD' in key for key in settings))
            for key, value in settings.items():
                if key.endswith(('_ENDPOINT', '_URL')):
                    self.assertTrue(value.startswith(self.origin))

    def test_bank_embedding_read_timeout(self):
        for role in ('spring', 'rag', 'jw'):
            key = 'RAG_ONLINE_EMBEDDING_TIMEOUT' if role == 'jw' else 'RAG_ONLINEEMBEDDINGTIMEOUT'
            self.assertEqual(observation_environment(role, self.origin)[key], '30s')
        card = observation_environment('card', self.origin, {'OTEL_SERVICE_NAME': 'domain'})
        self.assertFalse(any(k.startswith('RAG_ONLINE') for k in card))

    def test_profile_specific_exporters(self):
        spring = observation_environment('spring', self.origin)
        self.assertEqual(spring['MANAGEMENT_OTLP_METRICS_EXPORT_URL'], self.origin + '/v1/metrics')
        self.assertEqual(spring['SPRING_PROFILES_INCLUDE'], 'otel')
        jw = observation_environment('jw', self.origin + '/')
        self.assertIn('JavaExecutionLogAutoConfiguration', jw['SPRING_MAIN_SOURCES'])
        self.assertEqual(jw['OTEL_EXPORTER_OTLP_LOGS_ENDPOINT'], self.origin + '/v1/logs')
        for setting in ('LOGS', 'NATIVE_METRICS', 'SERVER_TURN_METRICS'):
            self.assertEqual(jw[f'WORKFLOW_BANK_{setting}_ENABLED'], 'true')
        card = observation_environment('card', self.origin, {'OTEL_SERVICE_NAME': 'card-domain'})
        self.assertEqual(card['CARD_APP_LOGS'], 'true')
        self.assertEqual(card['OTEL_INSTRUMENTATION_LOGBACK_APPENDER_ENABLED'], 'false')

    def test_process_only_direct_model_access(self):
        parent = {'http_proxy': 'example', 'HTTPS_PROXY': 'example', 'ALL_PROXY': 'example',
                  'NO_PROXY': 'localhost', 'JDK_JAVA_OPTIONS': '-Xmx512m', 'PROXY_BASE_URL': 'app'}
        child = direct_model_environment(parent)
        self.assertEqual(child['PROXY_BASE_URL'], 'app')
        self.assertEqual(child['NO_PROXY'], '*')
        self.assertFalse(set(child).intersection({'http_proxy', 'HTTPS_PROXY', 'ALL_PROXY'}))
        self.assertIn('-Djava.net.useSystemProxies=false', child['JDK_JAVA_OPTIONS'])
        self.assertIn('-Xmx512m', child['JDK_JAVA_OPTIONS'])
        self.assertEqual(child, direct_model_environment(child))
        self.assertEqual(parent['NO_PROXY'], 'localhost')

    def test_invalid_origin_and_explicit_opt_out(self):
        for url in ('', self.origin + '/v1/logs', 'http://user@localhost', 'http://localhost?x=1'):
            with self.assertRaises(ValueError):
                observation_environment('jw', url)
        self.assertEqual(observation_environment('spring', self.origin,
                         {'OTEL_LOGS_EXPORTER': 'none'})['OTEL_LOGS_EXPORTER'], 'none')


if __name__ == '__main__':
    unittest.main()
