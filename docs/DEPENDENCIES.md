# 실행 환경과 의존성

이 문서는 설치할 구성 요소와 프로젝트가 고정한 라이브러리 버전을 한곳에 모은다. Maven의 설치·해석 기준은 [pom.xml](../pom.xml), Python 패키지의 설치 기준은 [requirements.txt](../requirements.txt)이다.

## 실행 방식

| 구성 | 필요한 환경 | 동작 범위 |
|---|---|---|
| 로컬 데모 | JDK 25, Maven 3.9.x, 브라우저 | 실행형 WAR와 합성 데이터로 콘솔, 검색, Java 기반 분석, 보고서를 재현한다. 편집 내용과 보고서는 프로세스 메모리에 저장한다. |
| 로컬 Python 분석·벤치마크 | Python 3.12, pip, 가상환경, Python 패키지 | 합성 데이터 생성과 독립 평가를 실행한다. |
| 운영형 배포 | RHEL, JDK 25, 외부 Tomcat 11, Nginx, PostgreSQL, 앱 전용 Python 환경, 로그 원본 서버의 Fluent Bit | 실제 로그를 수집하고 DB에 저장한다. 외부 Tomcat에 WAR를 배포한다. |

## OS 및 운영 런타임

| 구성 요소 | 운영 확인값 또는 프로젝트 기준 | 역할 |
|---|---|---|
| OS·VM | RHEL 9.8, x86-64, 4 vCPU·8 GB | 관제 앱, 분석 실행 환경, 데이터베이스를 단일 VM에 배치 |
| JDK | 운영 Red Hat OpenJDK 25.0.3, 컴파일 대상 Java 25 | 외부 Tomcat과 애플리케이션 실행 |
| Tomcat | 운영 설치 기준 11.0.30, 데모 WAR 내장 엔진 11.0.27 | 운영 WAR 컨테이너와 로컬 데모 HTTP 서버 |
| Nginx | 운영 1.30.9 | HTTPS 종료 및 Tomcat으로 프록시 |
| PostgreSQL | 운영 설치본 19rc2, 사전 릴리스 | 로그·장비·보고서 저장, JDBC 루프백 연결 |
| Fluent Bit | 실수집 확인 5.2.1 | 원본 서버에서 Tail·파싱 후 HTTPS와 장비별 토큰으로 전송 |
| Python | 운영 앱 전용 3.12 가상환경 | WAR에 포함된 분석 모듈을 Java에서 실행 |

운영 경로는 **Fluent Bit → Nginx → Tomcat의 Spring Boot WAR → PostgreSQL**이다. Java는 고정 Python 모듈을 단일 작업으로 호출한다. DB 초기화, TLS 신뢰 및 수집기 구성은 [수집 가이드](../deploy/COLLECTION.md)와 [DB 초기화 SQL](../db/initialize.sql)을 참조한다.

## CI/CD 및 빌드 도구

| 도구 | 기준 | 역할 |
|---|---|---|
| GitLab Self-Managed 및 GitLab Runner | 기존 GitLab 프로젝트와 Linux Shell Runner 사용 | 테스트, WAR 빌드, 패키징, 수동 배포와 롤백 |
| JDK·Maven | CI 도구 스크립트는 Temurin 25.0.5.1+2 사용. Maven이 PATH에 없으면 3.9.11 사용 | 소스·의존성 검증, Java 테스트, 실행형 WAR 생성 |
| Python 3 | Runner에 설치된 인터프리터 | Python 단위 테스트, 비밀정보 검사, 스모크 응답 판정 |
| Bash, Git, OpenSSH, curl, tar/gzip, Coreutils, awk | Linux Shell 도구 | 패키지 설치와 체크섬 검증, 아티팩트 포장, SSH 전송, HTTPS 스모크 |

파이프라인과 도구 버전은 [GitLab CI 설정](../.gitlab-ci.yml)과 [CI 도구 스크립트](../scripts/ci-toolchain.sh)에서 관리한다. 배포 설정값은 [배포 가이드](../deploy/README.md)를 참조한다.

## Python 패키지

| 패키지 | 고정 버전 | 용도 |
|---|---|---|
| NumPy | 2.2.6 | 수치 배열과 통계 계산 |
| Pandas | 2.2.3 | 로그 데이터 처리와 시계열 집계 |
| SciPy | 1.15.3 | 통계 계산 |
| scikit-learn | 1.6.1 | Isolation Forest 기반 이상 탐지 |
| NetworkX | 3.4.2 | 토폴로지와 이벤트 상관분석 |

가상환경에서 `python -m pip install -r requirements.txt`를 실행한다. 하위 의존성을 포함한 설치 결과는 `python -m pip list`, 충돌 여부는 `python -m pip check`로 확인한다. 단위 테스트에는 표준 라이브러리 `unittest`를 사용한다.

## Java 및 WAR 라이브러리

| 계층 | 직접 의존성과 빌드에서 확인한 버전 |
|---|---|
| 프레임워크 | Spring Boot 4.0.10, Spring Framework 7.0.11 (MVC·Core·Beans·Context·Expression·AOP·JDBC·트랜잭션) |
| 웹·보안·뷰 | Spring Boot Web MVC·Security·Thymeleaf 스타터, Spring Security 7.0.9, Thymeleaf 3.1.7.RELEASE |
| 저장·파싱 | PostgreSQL JDBC 42.7.14, Apache Commons CSV 1.14.1, RE2/J 1.8 |
| 컨테이너 | Tomcat 스타터는 Maven `provided` 범위. 실행형 WAR의 데모 실행용 Tomcat 11.0.27은 `WEB-INF/lib-provided`에 포함 |
| 테스트·빌드 | Spring Boot Web MVC Test 스타터, JUnit 및 MockMvc, Spring Boot Maven Plugin, Maven WAR Plugin |

WAR의 주요 전이 라이브러리에는 Jackson Core/Databind 3.1.8과 Annotations 2.21, Micrometer 1.16.9, SLF4J 2.0.20·Logback 1.5.38·Log4j 브리지 2.25.5, SnakeYAML 2.5, Commons Codec 1.19.0·IO 2.20.0·Logging 1.3.6, AttoParser 2.0.10.RELEASE·Unbescape 1.1.8.RELEASE, Jakarta Annotations 3.0.0·JSpecify 1.0.1·Checker Qual 3.55.1이 있다. 테스트 범위와 전이 의존성을 포함한 해석 결과는 다음 명령에서 확인한다.

```sh
mvn dependency:tree
mvn help:effective-pom
jar tf target/my-log-analyzer.war
```

## UI 및 기타

| 구성 | 기준 |
|---|---|
| Apache ECharts | 6.0.0 로컬 번들. [라이선스](../src/main/resources/static/vendor/echarts/LICENSE)와 [NOTICE](../src/main/resources/static/vendor/echarts/NOTICE) 포함 |
| 프런트엔드 | Thymeleaf 템플릿, 자체 CSS·SVG, Vanilla JavaScript. Node.js 빌드나 CDN 없이 WAR로 배포 |
| 브라우저 | JavaScript, Fetch API, SVG 및 Canvas를 지원하는 브라우저. 화면 검증은 Microsoft Edge에서 수행 |
