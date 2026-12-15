"""Run unmodified JVM regression tests against the pinned Blackr source trees."""
from pathlib import Path
import re
import subprocess
import tempfile

private = Path(__file__).resolve().parents[2]/'private'
theme = private/'blackr-theme'
split = private/'blackr-split'
theme_cases = ('ArrivalInfoPolicy CustomSplitBarPolicy EdgePageMapping Gesture GlobalNoticePolicy '
               'Layout MarqueeTiming PauseOverlayPolicy RouteClock RouteProgress State ThemeMode WarmerSwipeMath')
split_cases = 'ClimateBridgeState PanelController WidgetRegistry'
cases = [base/'tests'/(case+'Test.java') for base, names in
         [(theme,theme_cases),(split,split_cases)] for case in names.split()]
sources = list((split/'src').rglob('*.java'))
for name in ('ArrivalInfoPolicy CustomSplitBarPolicy EdgeHandlePageMapping GlobalNoticePolicy '
             'BottomBarLayout BarPlacement GuidanceProxy MarqueeTiming PauseOverlayPolicy '
             'RouteClock RouteProgress NavScrollState ThemeMode WarmerSwipeMath').split():
    sources.append(next(theme.rglob(name+'.java')))
with tempfile.TemporaryDirectory() as tmp:
    sdk = Path.home()/'.local/share/android-sdk/platforms/android-19/android.jar'
    subprocess.run(['javac','-encoding','UTF-8','-cp',sdk,'-d',tmp,*sources,*cases], check=True)
    for path in cases:
        package = re.search(r'package ([\w.]+);',path.read_text(encoding='utf8'))
        name = (package[1]+'.' if package else '')+path.stem
        subprocess.run(['java','-ea','-cp',tmp,name],check=True)
    print('Upstream source tests passed:',len(cases))
    here=Path(__file__).parent
    subprocess.run(['javac','-encoding','UTF-8','-d',tmp,here/'PanelRestore.java',
                    here/'PanelRestoreTest.java'],check=True)
    subprocess.run(['java','-ea','-cp',tmp,'PanelRestoreTest'],check=True)
