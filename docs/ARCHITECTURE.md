# 아키텍처

관제 RHEL VM에서 Nginx가 HTTPS 요청을 받아 외부 Tomcat 11에 전달한다. JDK 25의 Spring Boot WAR가 PostgreSQL에 루프백으로 연결하고 정규화한 로그와 보고서 스냅샷을 저장한다. 별도 로그 원본 서버의 Fluent Bit는 장비별 토큰을 포함해 Nginx로 로그를 전송한다. 브라우저 화면은 내부망에서 로그인 없이 사용한다.

Java가 수집 인증, 정규화, JDBC, 작업 관리 및 Thymeleaf 화면을 담당한다. Python 분석 모듈은 WAR에 함께 배포하며 앱 전용 Python 3.12 가상환경에서 실행한다. Java ProcessBuilder는 고정된 모듈에 JSON/NDJSON을 전달하고 검증된 JSON 결과를 받는다. Python 분석 작업은 한 번에 하나 실행한다. DB가 없는 데모는 합성 데이터로 화면을 재현하며 편집 정보와 보고서를 메모리에 둔다.
