# CAD 뷰어 개발 문서

앱 사용법은 [README.md](README.md)에 있다. 이 문서는 프로젝트의 배경, 구조, 빌드 방법, 내부 설계와 검증 현황을 다룬다.

## 배경

Glodon의 CAD Reader 3.9.0(`com.glodon.drawingexplorer`)과 비슷한 구성의 도면 뷰어를 새로 만든 프로젝트다.

원본 분석은 기기에 설치된 앱을 대상으로 했다.

- adb로 APK를 받아 매니페스트, 권한, 연결 파일 형식(DWG, DXF, PDF, ZIP, RAR, CRP), 네이티브 라이브러리 목록을 확인했다.
- 앱을 실행해 파일 목록, 뷰어, 그리기, 측정, 레이어, 레이아웃, 도구, 설정 화면을 직접 눌러 보며 화면 구성과 메뉴 항목을 기록했다.
- 개발 환경에 JADX와 apktool이 설정돼 있지 않아 원본 코드 디컴파일은 하지 않았다.

코드, 아이콘, 샘플 도면은 모두 새로 작성했다. 원본의 코드와 리소스는 들어 있지 않다. 원본 앱의 샘플 DWG는 변환과 표시를 시험하는 입력으로만 썼고 프로젝트와 APK에 넣지 않았다.

## 기술 구성

| 항목 | 값 |
|---|---|
| 패키지 | `dev.cadviewer.app` |
| 언어 | Kotlin 2.2.20, C(네이티브) |
| 빌드 | Gradle 8.14, Android Gradle Plugin 8.13.1, JDK 17 |
| SDK | compileSdk 36, targetSdk 35, minSdk 26 |
| NDK | 27.1.12297006, CMake 3.22.1 |
| ABI | arm64-v8a, armeabi-v7a |
| 의존성 | `androidx.core:core-ktx` 1.13.1 (FileProvider, PathParser) |
| 테스트 | JUnit 4.13.2 |

UI는 XML 레이아웃 없이 코드로 구성한다. Compose와 AppCompat은 쓰지 않는다.

## 폴더 구조

```
app/
  build.gradle.kts
  src/main/
    AndroidManifest.xml
    assets/sample.dxf            내장 샘플 도면 (tools/gen_sample.py로 생성)
    cpp/
      CMakeLists.txt             libdwgjni.so 빌드
      dwgjni.c                   JNI 진입점
      config/config.h            Android용으로 손으로 쓴 LibreDWG 설정
      libredwg/                  LibreDWG 0.13.3 소스 중 필요한 부분
    java/dev/cadviewer/app/
      cad/Drawing.kt             도면 모델 (Layer, Batch, Fill, TextItem, ArcInfo, Space), ACI 색상표
      cad/DxfParser.kt           DXF 읽기와 블록 전개, 스플라인/폴리선 계산, 문자 코드 처리
      dwg/DwgNative.kt           JNI 브리지
      view/CadView.kt            렌더링, 터치, 스냅, 측정/그리기 도구
      data/Store.kt              최근 열람, 즐겨찾기, 설정, 단위 환산(Fmt), 주석(Anno)
      ui/HomeActivity.kt         파일 화면, 내 정보
      ui/ViewerActivity.kt       도면 뷰어 화면과 패널
      ui/PdfActivity.kt          PDF 뷰어
      ui/Icons.kt                24x24 격자 경로로 정의한 아이콘
      ui/Ui.kt                   뷰 생성 도우미
    res/                         문자열, 테마, 런처 아이콘, FileProvider 경로
  src/test/.../ParserTest.kt     파서 단위 테스트
tools/gen_sample.py              샘플 도면 생성 스크립트
```

Kotlin 소스는 약 4,000줄이다.

## 빌드와 설치

프로젝트에 Gradle 래퍼가 없다. 설치된 Gradle 8.14를 직접 실행한다.

```bash
export JAVA_HOME=/opt/homebrew/Cellar/openjdk@17/17.0.15/libexec/openjdk.jdk/Contents/Home
GRADLE=$(ls -d ~/.gradle/wrapper/dists/gradle-8.14-all/*/gradle-8.14/bin/gradle)

$GRADLE :app:assembleDebug
adb install -r ~/Library/Caches/AndroidCADViewer-build/app/outputs/apk/debug/app-debug.apk
```

`local.properties`의 `sdk.dir`이 Android SDK 위치를 가리켜야 한다.

### 빌드 출력 위치

빌드 출력은 프로젝트 폴더가 아니라 `~/Library/Caches/AndroidCADViewer-build/`에 생긴다. 프로젝트 폴더가 클라우드 동기화 대상이라 빌드 중간 파일이 `merger 2.xml`처럼 중복 생성됐고, 그 때문에 리소스 병합 단계가 실패했다. 루트 `build.gradle.kts`에서 `layout.buildDirectory`를, `app/build.gradle.kts`에서 CMake의 `buildStagingDirectory`를 캐시 폴더로 옮겨 해결했다. 프로젝트를 동기화되지 않는 위치로 옮기면 이 설정은 지워도 된다.

### 네이티브 빌드

`app/src/main/cpp/CMakeLists.txt`가 있으면 Gradle이 `libdwgjni.so`를 함께 빌드한다. 파일이 없으면 네이티브 빌드를 건너뛰고, 앱은 DWG를 열 때 변환 모듈이 없다고 안내한다(`DwgNative.available`).

### 샘플 도면 다시 만들기

```bash
python3 tools/gen_sample.py app/src/main/assets/sample.dxf
```

사무동 1층 평면도를 만든다. 블록(기둥, 문, 창, 책상), 해치, 타원, 스플라인, 한글 문자, 뷰포트가 있는 A3 배치가 들어 있어 파서와 렌더러의 여러 경로를 한 번에 확인할 수 있다.

## 처리 흐름

```
DWG 파일 ──(libdwgjni: LibreDWG)──> DXF(캐시) ─┐
DXF 파일 ──────────────────────────────────────┴─> DxfParser ──> Drawing ──> CadView
```

### DWG 변환

DWG는 직접 해석하지 않는다. `DwgNative.dwgToDxf(inPath, outPath)`가 LibreDWG로 DWG를 읽어 ASCII DXF로 쓰고, 그 DXF를 같은 파서로 읽는다.

- 변환 결과는 앱 캐시 폴더에 `dwg_<경로 해시>_<수정 시각>_<크기>.dxf`로 저장한다. 같은 파일을 다시 열면 변환을 건너뛴다.
- 반환값 0이 성공이다. LibreDWG 오류 중 치명적이지 않은 것(128 미만)은 DXF가 써졌으면 성공으로 본다. 실패하면 출력 파일을 지우고 오류 비트마스크를 돌려준다.
- LibreDWG에 정적 상태가 있어 변환은 뮤텍스로 직렬화한다.
- 변환 중 해당 스레드에서 난 SIGSEGV, SIGBUS, SIGFPE, SIGABRT는 `sigsetjmp`로 잡아 오류 코드로 돌려준다.
- 인코더, DXF/JSON 가져오기, JSON 출력은 빌드에서 뺐다. 그래도 `dynapi.c`와 `dwg_api.c`를 뺄 수 없어 라이브러리 크기가 ABI당 7~8MB(strip 기준)다.

### DXF 파서 (`cad/DxfParser.kt`)

1. **문자 인코딩 판별**: 파일 앞 1MB를 읽어 `$ACADVER`와 `$DWGCODEPAGE`를 찾는다. AC1021 이상이거나 내용이 유효한 UTF-8이면 UTF-8로, 아니면 코드페이지(949, 936, 932, 950, 125x)에 맞는 문자셋으로 읽는다. `\U+XXXX` 이스케이프도 풀어 준다.
2. **섹션 읽기**: HEADER(단위, 버전), TABLES(LAYER, BLOCK_RECORD), BLOCKS, ENTITIES, OBJECTS(LAYOUT 이름)를 읽는다. 나머지 섹션은 건너뛴다.
3. **엔티티 해석**: LINE, LWPOLYLINE, POLYLINE, CIRCLE, ARC, ELLIPSE, SPLINE, LEADER, 3DFACE, SOLID, TRACE, HATCH, TEXT, MTEXT, ATTRIB, ATTDEF(상수 속성), INSERT, ACAD_TABLE, DIMENSION, VIEWPORT를 처리한다. POINT와 그 밖의 엔티티는 무시한다.
4. **전개**: 블록 참조를 재귀적으로 펼쳐 공간(모델, 각 배치)별 표시 목록으로 만든다. 블록 안 레이어 0과 BYBLOCK 색상은 INSERT의 값을 물려받는다. 치수는 익명 블록(`*D…`)을 그대로 그린다.

배치는 `*Paper_Space…` 블록과 ENTITIES의 `67=1` 엔티티에서 모으고, 이름과 순서는 LAYOUT 객체에서 가져온다. LAYOUT 정보가 없으면 `Layout1`, `Layout2`로 이름을 붙인다.

돌출 방향(210/220/230)은 Z가 음수인 경우의 X 뒤집기만 처리한다. 임의 방향의 OCS는 지원하지 않는다.

### 도면 모델 (`cad/Drawing.kt`)

좌표는 공간마다 원점(`Space.ox`, `oy`)을 빼고 `Float`로 저장한다. 원점은 처음 만난 좌표로 잡는다. 좌표값이 큰 도면에서도 확대했을 때 정밀도를 유지하기 위한 처리다.

| 타입 | 내용 |
|---|---|
| `Batch` | 레이어, 색상, 선 굵기가 같은 선분 묶음. `x1,y1,x2,y2` 배열 |
| `ArcInfo` | 균일 변환 아래의 원과 호. 그릴 때마다 화면 크기에 맞춰 분할한다 |
| `Fill` | SOLID와 HATCH 경계. 여러 루프를 짝홀 규칙으로 채운다 |
| `TextItem` | 위치, 높이, 회전, 정렬, 줄 목록 |
| `ViewportRef` | 배치의 뷰포트. 모델 공간의 보기 중심과 배율 |

색상 7번과 미지정 색은 `COLOR_FG`로 두고 그릴 때 배경에 따라 흰색이나 검정색으로 바꾼다. 비균일 축척 블록 안의 원과 호는 `ArcInfo`로 두지 않고 선분으로 미리 분할한다.

### 렌더링 (`view/CadView.kt`)

- 뷰 상태는 화면 중심의 도면 좌표(`cx`, `cy`)와 배율(`scale`) 세 값이다.
- 선분은 직접 화면 좌표로 변환해 버퍼에 모은 뒤 `drawLines`로 그린다. 화면 밖 선분은 버리고, 좌표가 ±30,000px를 넘는 선분은 Liang-Barsky로 잘라 래스터라이저 오차를 막는다.
- 호는 화면상 반지름에 맞춰 분할 수를 정한다(최대 4,096). 확대해도 각이 지지 않는다.
- 문자는 화면 높이 4px 미만이면 선 하나로 대신 그리고, 1.2px 미만이면 생략한다.
- 배치의 뷰포트는 클립 영역을 잡고 모델 공간을 한 번 더 그린다.
- 선분 수가 120,000을 넘는 공간은 무거운 도면으로 보고, 작업 스레드에서 비트맵에 그린 뒤 화면에는 그 비트맵을 현재 뷰에 맞춰 변환해 보여 준다. 이동이나 확대 중에는 이전 비트맵이 늘어나 보이다가 새 렌더링이 끝나면 바뀐다.
- 주석과 도구 표시는 항상 UI 스레드에서 그 위에 직접 그린다.

### 스냅과 선택

탭 위치에서 18dp 안의 가장 가까운 정점(선분 끝, 호 끝, 원 중심과 사분점)을 찾는다. 공간 색인 없이 묶음의 경계 상자로 거른 뒤 전수 비교한다. 탭할 때만 실행하므로 색인을 두지 않았다. 레이어 선택과 호 선택은 22dp 안의 가장 가까운 선분이나 호를 쓴다.

### 주석 저장

주석(`Anno`)은 종류, 도면 절대 좌표, 문자, 색상, 공간 이름, 부가 수치(호의 중심, 반지름, 각도)를 가진다. 파일 경로의 SHA-1을 이름으로 앱 내부 저장소 `files/anno/<해시>.json`에 저장한다. 측정값은 좌표에서 그릴 때마다 계산하므로 단위 설정을 바꾸면 표시가 따라 바뀐다. 파일 이름을 바꾸거나 옮기면 경로가 달라져 주석이 이어지지 않는다.

### 설정과 목록

`SharedPreferences("cad")`에 최근 열람(최대 60개), 즐겨찾기, 색상, 단위, 정밀도, 측정 스케일을 저장한다. 레이어 표시 상태는 저장하지 않는다.

## 테스트

`ParserTest`는 `cad.files` 시스템 속성으로 받은 DXF를 파싱해 공간별 선분, 호, 문자, 채움 개수와 경계 상자를 출력한다. 단정문은 없고 출력으로 확인하는 용도다.

```bash
$GRADLE :app:testDebugUnitTest --rerun-tasks -i \
  -Dcad.files=$PWD/app/src/main/assets/sample.dxf,/path/to/other.dxf
```

## 검증 현황

기기는 Galaxy S20+(SM-G986N, Android 13, arm64)다.

**기기에서 확인함**

- 샘플 DXF 열기와 표시, 이동과 확대
- 거리 측정, 영역 측정(5500 x 4500 사각형에서 면적 24,750,000, 둘레 20,000)
- 클라우드 주석 그리기
- 레이어 목록, 레이아웃 전환과 뷰포트 표시
- 설정의 색상 탭과 표시 & 정밀도 탭 표시
- 도면 내 텍스트 검색
- AC1027(AutoCAD 2013) DWG 한 개를 JNI로 변환해 열기
- 2쪽 PDF 열기
- 모든 파일 탭(앱 폴더 범위), 내 정보 화면

**확인하지 못함**

- AC1027 이외 버전의 DWG
- armeabi-v7a 라이브러리 실행(빌드만 확인)
- 무거운 도면의 비트맵 렌더링 경로(실제 대용량 파일로 돌려 보지 않음)
- 각도, 호 길이, 반지름, 좌표, 연속 측정과 선, 지시선, 사각형, 타원, 스케치, 텍스트, 시퀀스 도구의 기기 동작
- 전체 저장소 접근 권한을 허용한 상태의 폴더 탐색과 파일 검색
- 다른 앱에서 연결 프로그램으로 여는 경로, ZIP 압축 해제, 스냅샷 공유
- ART 안에서의 네이티브 충돌 보호(명령줄 시험 프로그램에서만 확인)

## 원본과 다른 점

| 원본 기능 | 이 앱 |
|---|---|
| 계정, VIP, 광고, 결제 | 없음 |
| 오디오 주석 | 없음 |
| RAR 압축 해제 | 없음. ZIP만 지원 |
| CRP 형식 | 없음 |
| 사진 | 원본 동작을 확인하지 못해 화면 스냅샷 저장으로 구현 |
| 가상 마우스 | 없음. 탭과 자동 스냅으로 대신함 |

## 알려진 제한

- 바이너리 DXF는 읽지 않는다.
- MLEADER, IMAGE, WIPEOUT, 3D 솔리드, MLINE은 그리지 않는다.
- 해치 무늬는 무늬선을 계산하지 않고 경계를 반투명(알파 56/255)으로 채운다.
- 선 종류(점선, 일점쇄선)는 반영하지 않고 모두 실선으로 그린다.
- MTEXT는 자동 줄바꿈을 하지 않고 서식 코드만 걷어 낸다.
- SHX 글꼴 대신 시스템 글꼴을 쓴다. `%%127`~`%%160` 범위의 문자 코드는 Φ로 바꾼다.
- 뷰포트는 회전(twist)과 3D 보기 방향을 무시한다. 번호 1인 뷰포트는 용지 전체 뷰포트로 보고 건너뛴다.
- 변환된 DXF 캐시를 지우는 기능이 없다. 시스템이 캐시를 정리하거나 앱 데이터를 지울 때 없어진다.
- 뷰어 화면은 회전 등 구성 변경을 직접 처리한다(`configChanges`). 프로세스가 종료되면 보던 위치와 레이어 상태는 복원되지 않는다.

## 라이선스

앱에 GNU LibreDWG 0.13.3이 정적으로 포함된다. LibreDWG는 GPLv3이므로 이 앱을 배포하면 앱 전체에 GPLv3 조건이 적용된다. 라이선스 전문은 `app/src/main/cpp/libredwg/COPYING`에 있다.
