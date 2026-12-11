# MY Log Analyzer

장애가 나면 운영자는 여러 서버에 접속해 서로 다른 형식의 로그를 열고, 시간대와 오류 메시지를 맞춰 보며 원인을 좁힙니다. 로그가 조용할 때도 실제로 이벤트가 없는지, 수집이 멈췄는지부터 확인해야 합니다. 이런 반복 작업을 줄이기 위해 MY Log Analyzer를 만들었습니다.

MY Log Analyzer는 여러 서버의 로그를 한곳에 모아 민감값을 마스킹하고, 같은 화면에서 수집 상태와 오류 추이를 확인하는 웹 관제 도구입니다. 히트맵으로 오류가 몰린 시간대를 찾고, 수집원별 분포와 검색 결과를 대조해 먼저 살펴볼 장비와 로그를 좁힐 수 있습니다. 확인한 결과는 기간별 보고서로 저장해 교대 근무나 장애 회고에 활용합니다.

**프로젝트 자료** · [소개 자료 PDF](docs/presentation/MY-Log-Analyzer.pdf) · [합성 입력](samples/quick.ndjson) · [정답 레이블](samples/quick.labels.json) · [측정값](samples/quick.metrics.json)

**설치 전 확인** · [전체 실행 환경 및 의존성 명세](docs/DEPENDENCIES.md)에서 로컬 데모와 운영 환경, CI 도구, Java·Python·UI 라이브러리를 확인할 수 있습니다.

## 로컬에서 바로 실행하기

JDK 25와 Maven 3.9.x가 필요합니다. Java 실행 파일이 PATH에 잡혀 있거나 JAVA_HOME으로 지정되어 있는지 확인합니다.

```sh
java -version
mvn -version
mvn clean verify
java -jar target/my-log-analyzer.war --spring.profiles.active=demo --server.port=18080
```

[로컬 콘솔](http://127.0.0.1:18080/)에서 상단 **더미데이터**를 켜면 15개 합성 디바이스, 30개 수집원, 1,920건의 시간·심각도별 로그가 추가됩니다. 데이터베이스 없는 데모에서도 상세검색, 라이브 시뮬레이션, 파일 분석, 장비 편집, 보고서 작성·비교를 실행할 수 있습니다. 데모에서 편집한 정보와 보고서는 프로세스 메모리에 보관됩니다. 실서비스에 연결했을 때 같은 메뉴를 사용하며, 더미데이터를 끄면 실데이터만 조회됩니다.

### 화면 재현 순서

1. **Overview**에서 합성 이벤트 1,920건, 심각도 분포, 시간별 추이를 확인합니다. 더미데이터를 끄면 DB 없는 데모의 이벤트 수는 0이 됩니다. 다시 켜면 화면과 검색 범위에 합성 이벤트가 돌아옵니다.
2. **Collection → Targets → Devices**에서 시험 장비와 로그 경로를 등록합니다. **Log assets**에서 수집원 상태와 스위치를 확인하고, **Infrastructure → Topology**에서 망별 배치를 확인합니다. 실제 전송 검증에는 실서버와 Fluent Bit가 필요합니다.
3. **Logs → Search**에서 심각도 또는 정규식으로 검색해 CSV를 다운로드합니다. **Live search**는 수집원 4개까지 선택해 각 패널에서 최근 이벤트를 봅니다. 로컬 데모의 라이브 로그는 합성 스트림입니다.
4. **Analytics → Event heatmap**에서 오류가 몰린 시간대를 찾고, **Source profile**에서 수집원별 건수와 비중을 비교합니다. **Manual analysis**에서는 기간과 수집원을 선택하거나 TXT·LOG·CSV 파일을 업로드합니다. CSV 예제는 헤더 `timestamp,severity,message`와 ISO 8601 타임스탬프를 사용합니다.
5. **Reports → Report center**에서 같은 기준일의 일간·주간 보고서를 각각 생성합니다. **보고서 보기**에서 요약·추이·조치와 인쇄 서식을 확인하고, **Comparison**에서는 두 기간의 건수와 일평균을 함께 봅니다. **Detection benchmark**에서는 운영 데이터 선택과 별개로 합성 Quick의 측정값을 확인합니다.

## 사용 순서

| 화면 | 할 수 있는 일 |
|---|---|
| Overview | 최근 24시간 이벤트·오류율·발신 장비를 확인합니다. Recent events의 각 열 제목으로 오름차순·내림차순 정렬을 바꿉니다. |
| Collection | 등록·TLS·포트·로그 회전 가이드를 읽습니다. Connection Status에서 최근 24시간 보관량·상위 수집원, 최근 60초 라인/초, 정상·지연·미수신·중지 구분을 확인합니다. |
| Collection → Targets | 신규 디바이스와 여러 로그 수집원을 등록하고 편집합니다. 장비 또는 로그 단위로 수집을 멈출 수 있습니다. 삭제해도 이미 저장된 로그는 보존됩니다. |
| Targets → Infrastructure | Topology에서 망별 장비와 상태를 확인하고 편집합니다. Infra objects에서 망 구분·서버 구분을 추가합니다. |
| Logs → Search | KST 기간, 심각도, 디바이스·로그, 문자열 또는 RE2/J 정규식을 조합하고 CSV로 저장합니다. 라이브 검색에서 최대 4개 수집원을 조회할 수 있습니다. |
| Analytics | 데이터 범위와 적용 방법을 확인하고, 이상 행의 상세 브리핑과 어드바이스를 봅니다. 수동분석과 분석 도구는 선택한 로그를 분석하거나 외부 TXT·LOG·CSV를 읽어 결과를 제공합니다. |
| Analytics → Event heatmap / Source profile | 시간대와 심각도를 교차해 집중 구간을 찾고, 소스별 심각도 분포를 비교해 확인할 수집원을 좁힙니다. |
| Reports | 일간·주간·월간·분기·연간·비주기 보고서를 생성합니다. 상세 보기에서 요약·심각도 분포·추이·조치 항목을 A4로 인쇄하거나 Markdown으로 저장합니다. 비교 탭은 기간이 다른 보고서의 건수와 일평균 환산 값을 함께 표시합니다. |
| Reports → Detection benchmark | 고정 합성 로그의 정답 레이블로 측정한 정밀도, 재현율, F1, 오탐을 비교합니다. 운영 데이터 스위치와 별도로 제공됩니다. |

![대시보드 실행 화면](docs/images/dashboard.png)

## 실서버 구성

1. PostgreSQL에 [db/initialize.sql](db/initialize.sql)로 전용 DB·앱·읽기 계정, 수집 스키마와 보고서 테이블을 구성합니다. 기존 설치라면 [수집 제어 마이그레이션](db/collector-controls.sql)과 [운영 화면 마이그레이션](db/workspace.sql)을 필요한 순서대로 적용합니다. 비밀번호는 설정 파일 또는 승인된 환경 변수에서 읽습니다.
2. JDK 25의 Tomcat 11에 WAR를 배치합니다. 대상 환경의 `.config/myla/application.properties`에 수집 활성화, JDBC, Python 경로를 설정합니다. [수집·배포 가이드](deploy/COLLECTION.md)
3. 앱 계정에 Python 3.12 가상환경을 만들고 [requirements.txt](requirements.txt)를 설치합니다. 분석 모듈 소스는 WAR에 들어가며 Tomcat이 그 가상환경을 호출합니다.
4. 로그 원본 서버에 Fluent Bit를 설치하고 Targets가 발급한 URL과 토큰으로 전송합니다. 예를 들어 URL에 `?source=app-access`를 붙여 수집원을 지정합니다. 수집기에서 Nginx HTTPS 진입점으로 연결하며, Tomcat과 PostgreSQL은 내부 연결 경로에서 사용합니다.
5. Path에는 `/var/log/app/app-*.log` 같은 glob을 사용합니다. 회전 파일 정규식 예시는 `^app-[0-9]{8}[.]log$`입니다. GUI는 경로·형식·패턴을 설정 정보로 보존하며, Fluent Bit에서 실제 장비에 맞게 Tail·Exclude_Path·상태 DB·권한을 구성합니다.

내부 관제 주소에 접속하면 로그인 없이 대시보드, 로그 조회, 수집 관리와 보고서 기능을 사용합니다. 수집 에이전트는 장비별 토큰으로 인증합니다. 보고서 결재는 초안 → 검토 → 승인 순서이며, 승인 상태와 현재 코멘트를 보관합니다.

보고서는 생성 시점까지의 기간별 스냅샷을 저장합니다. 이전 형식의 보고서는 집계와 결재 이력을 계속 열 수 있고, 새로 생성한 보고서부터 기간 내 추이 차트가 표시됩니다. 서로 다른 더미데이터 설정이나 겹치는 기간을 비교하면 비교 화면에 조건이 표시됩니다.

## 분석 기준과 재현

운영 화면은 서버·수집원별 5분 오류 건수를 직전 6개 구간과 비교합니다. Rolling 3σ와 MAD가 이상 근거를 제시하며, 심각도 프로파일과 메시지 템플릿 집계를 별도 도구로 실행할 수 있습니다. 상세검색과 수동 로그 분석은 최근 후보 최대 20,000건을 검사합니다. 라이브 패널은 5초마다 수집원당 최신 60건까지 읽습니다. 외부 파일은 분석 요청 안에서만 사용하며 운영 로그로 저장하지 않습니다.

배포본 내 Python 모듈과 평가 도구로 MAD, Rolling statistics, Isolation Forest를 동일 Ground Truth에서 비교할 수 있습니다. Quick 독립 평가의 1,000건은 고정 시드 합성 시험세트입니다. 화면의 운영·데모 건수와 별개입니다.

```sh
python -m pip install -r requirements.txt
python scripts/generate_synthetic.py --size quick --seed 42 --events quick.ndjson --labels quick.labels.json
python scripts/evaluate_synthetic.py quick.ndjson quick.labels.json
python -m unittest discover -s tests
```

- [합성 Quick 입력](samples/quick.ndjson) · [정답 파일](samples/quick.labels.json) · [측정 결과](samples/quick.metrics.json)
- `--size standard`는 50,000건, `large`는 1,000,000건을 생성합니다. 정답 파일은 분석 모듈에 전달하지 않습니다.
- [Java 의존성](pom.xml) · [Python 의존성](requirements.txt) · [Apache ECharts 라이선스](src/main/resources/static/vendor/echarts/LICENSE)

### 평가 결과

고정 시드 Quick 합성 1,000건 기준입니다. 정답 레이블은 탐지 입력과 분리하고, 평가 시 탐지 결과와 대조합니다.

| 방법 | Precision | Recall | F1 | 오탐 |
|---|---:|---:|---:|---:|
| MAD | 1.000 | 0.947 | 0.973 | 0 |
| Rolling statistics | 1.000 | 0.368 | 0.538 | 0 |
| Isolation Forest | 0.358 | 1.000 | 0.528 | 34 |

기록된 Quick 실행 시간은 0.747초, 처리량은 약 1,339건/초입니다. 해당 합성 시나리오와 실행 환경의 측정값이며 운영 수집 처리량과 구분합니다. 실서버의 일반 요청 로그는 저장 건수 증가를 별도로 확인했습니다.

## 빌드와 배포 검증

내부 GitLab CI는 소스·비밀정보 검사, Java/Python 테스트, WAR 빌드, 체크섬이 포함된 배포 패키지 생성, 수동 배포, HTTPS 스모크 순서로 구성됩니다. 스모크는 상태 응답의 빌드 리비전과 배포 커밋 SHA를 대조합니다. 롤백 작업은 백업 WAR를 복원합니다. [파이프라인](.gitlab-ci.yml) · [배포 절차](deploy/README.md)

## LLM 활용 및 디버깅

Claude Code는 수집 상태 SQL, 로그 조회, 보고 기간 계산과 RE2/J 정규식 코드의 검토 가능한 초안을 작성했습니다. Codex는 실제 스키마와 권한에 맞춰 적용하고, Java/Python 테스트와 독립 서버 검증을 수행했습니다.

외부 Tomcat에서만 Python이 실패했을 때 동일한 입력으로 프로세스를 직접 실행해 Python 환경부터 확인했습니다. 문제는 WAR 리소스를 읽는 공용 스레드의 클래스 로더였습니다. 웹앱 클래스 로더를 지정하고 WAR 종료 시 정리되는 단일 분석 실행기로 변경한 뒤 실제 HTTP 요청으로 재검증했습니다.

운영 검증에서 닫히지 않은 정규식 괄호가 HTTP 500을 유발했습니다. Tomcat 로그의 RE2/J 예외를 확인하고 입력 오류를 HTTP 400으로 반환하도록 수정했습니다. 더미데이터 전환은 실데이터 화면을 유지하면서 합성 행을 추가·제외하도록 바꾼 뒤 두 모드의 운영 집계와 검색 결과를 대조했습니다.

[프롬프트 기록](docs/PROMPTS.md) · [개발 기록](docs/DEVELOPMENT_LOG.md)
