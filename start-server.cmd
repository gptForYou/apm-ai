@echo off
"D:\jdk17\bin\java.exe" -Dapm.receiver.grpc-port=5299 -Dserver.port=52599 -jar E:\other\apm-ai\apm-all-in-one\target\apm-all-in-one-1.0.0-SNAPSHOT.jar > E:\other\apm-ai\apm-server-stdout.log 2> E:\other\apm-ai\apm-server-stderr.log
