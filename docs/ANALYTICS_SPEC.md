# 분석 명세

시간 버킷별 로그/오류·응답시간 집계와 Rolling Statistics, MAD, Isolation Forest를 비교한다. 시간창·Correlation ID와 NetworkX 토폴로지로 사건을 묶고 타임라인 및 근본 원인 후보를 설명한다. 실행 동시성 1, 초기 제한 300초와 연산 스레드 최대 2. 분석 입력에서 Ground Truth 제외. 별도 평가 단계에서만 레이블을 조인한다.
