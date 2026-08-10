
// APM Agent configuration
jvmArgs = [
        '-javaagent:E:\\other\\apm\\apm-agent\\apm-agent-all\\target\\apm-agent-all-1.0.0-SNAPSHOT.jar',
        '-Dapm.log4j.sql.path=E:\\other\\apm\\apm-logs.sql',
        '-Dapm.agent.scan.packages=com.yszr',
        '-Dapm.agent.enabled=true',
        '-Dapm.agent.service.name=module-mng',
        '-Dapm.agent.reporter.grpc-endpoint=localhost:11800',
        '-Dbeetlsql.debug.log=E:\\other\\apm\\beetlsql-debug.log'
]