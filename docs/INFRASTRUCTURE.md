# 인프라

RHEL 9.8 표준, 4 vCPU와 8 GB. 웹, WAS, DB, 분석기는 단일 VM. 기존 GitLab Runner 호스트가 최초 수집 대상이다. 호스트와 포트, 인증자료는 환경별 설정으로 관리한다. 사용자 설치 범위는 Linux, JDK, Tomcat, Nginx, PostgreSQL 엔진이다. 프로젝트는 초기화 SQL, 애플리케이션 설정, Python 환경, 수집기 설정과 배포를 제공한다. Linux 원본은 별도 대조한다.
