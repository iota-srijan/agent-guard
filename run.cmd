@echo off
rem Runs a main class with JDK 25. Default: agentguard.M2RunOne (see exec.mainClass in pom.xml).
rem Another one: run.cmd -Dexec.mainClass=agentguard.M0SmokeTest
set "JAVA_HOME=C:\Program Files\Java\jdk-25"
call "%~dp0mvnw.cmd" -q compile exec:java %*
