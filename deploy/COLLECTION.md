# GitLab 로그 수집과 Python 런타임

Python 코드는 WAR의 `WEB-INF/classes/analytics/`에 포함된다. `myla-service` 전용 가상환경을 외부에 설치한다. WAR는 고정 모듈을 작업 디렉터리에 풀고 절대 경로의 인터프리터로 실행한다. 한 번에 한 건을 실행하며 제한은 45초다.

앱 계정의 홈 아래 `.config/myla/application.properties`에서 수집 기능, JDBC, 가상환경을 설정한다. 파일 모드는 0600이다. PostgreSQL 초기화는 `db/initialize.sql`을 사용한다.

## 수집 대상 GitLab 서버

수집기 인바운드 포트는 없다. GitLab 서버에서 앱 서버의 Nginx HTTPS 포트로 아웃바운드 연결한다. 인증서의 SAN에 있는 호스트명과 사설 CA 공개 인증서를 사용한다. Runner의 앱 서버 SSH는 배포용이다.

1. 내부 관제 주소에서 **Collection → Targets**를 연다.
2. **Register target** 탭에서 서버 이름과 호스트를 입력하고 **Register target** 버튼을 누른다.
3. 표시된 ingest URL 경로와 일회 표시 Bearer 토큰을 수집기 환경에 주입한다.
4. `deploy/fluent-bit.conf`를 지정한다. 실행 계정에 수집할 파일 읽기 권한과 상태 디렉터리 쓰기 권한을 부여한다. 초기 대상은 GitLab Nginx의 접근 로그로 제한한다.
5. GitLab에서 새 요청을 발생시키고 대상별 **Accepted events**, **Last received**, **Recent logs**를 확인한다. **Run analysis**는 현재 선택한 데이터 세트의 최근 24시간을 분석한다.

영구 실행에는 `deploy/myla-fluent-bit.service.in`에서 `@AGENT_DIR@`와 `@ENGINE_DIR@`를 배치 경로로 치환한다. 관리자가 유닛을 시스템에 등록하면 Fluent Bit 프로세스는 `myla-service`으로 실행된다. 로그 회전 후 새 파일에도 필요한 읽기 권한이 유지되는지 확인한다.

| 변수 | 설정값 |
|---|---|
| MLA_GITLAB_LOG_PATH | 대상 서버에서 확인한 GitLab Nginx 로그 파일 |
| MLA_FLUENT_STATE | 에이전트의 쓰기 가능 상태 경로 |
| MLA_INGEST_HOST | 인증서 SAN에 등록된 이름 |
| MLA_INGEST_TLS_NAME | TLS 검증과 SNI에 사용할 인증서 이름 |
| MLA_INGEST_PORT | Nginx HTTPS 포트 |
| MLA_INGEST_PATH | GUI가 발급한 경로 |
| MLA_INGEST_TOKEN | GUI에서 한 번 표시되는 Bearer 토큰 |
| MLA_INGEST_CA | 사설 CA 공개 인증서 파일 |
