from pathlib import Path
import subprocess
import tempfile
import unittest
from test_control_java import java_tools

ROOT = Path(__file__).resolve().parents[1]


class MapWalkDetourTest(unittest.TestCase):
    def test_preserves_remaining_route(self):
        javac, java = java_tools()
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            (folder / 'Control.java').write_text("""package dev.pgrazor;
final class Control {
 static final MotionEngine engine=new MotionEngine();
 static void startAutoWalk(double[][] p,boolean loop){engine.walkRoute(p,loop);}
}""")
            (folder / 'SpinCooldownCoordinator.java').write_text("""package dev.pgrazor;
final class SpinCooldownCoordinator {
 static long oldToken,newToken;
 static void rebindWalk(long old,long next){oldToken=old;newToken=next;}
}""")
            (folder / 'Test.java').write_text("""package dev.pgrazor;
public class Test {
 static void check(boolean v){if(!v)throw new AssertionError();}
 public static void main(String[] args){
  Control.engine.position(0,0);
  Control.startAutoWalk(new double[][]{{0,0},{0,.001},{0,.002}},false);
  long original=Control.engine.routeGeneration();
  MapWalkDetour.walk(.001,0);check(MapWalkDetour.canResume());
  MapWalkDetour.walk(.002,0);MapWalkDetour.resume();
  MotionEngine.RouteSnapshot route=Control.engine.routeSnapshot();
  check(route!=null&&route.points.length==2&&route.points[0][1]==.001);
  check(SpinCooldownCoordinator.oldToken==original&&!MapWalkDetour.canResume());
  MapWalkDetour.walk(.003,0);Control.engine.stop();check(!MapWalkDetour.canResume());
 }
}""")
            src = ROOT / 'src/dev/pgrazor'
            subprocess.run([str(javac), '-d', tmp, str(src / 'MotionEngine.java'),
                str(src / 'MapWalkDetour.java'), *map(str, folder.glob('*.java'))], check=True)
            subprocess.run([str(java), '-cp', tmp, 'dev.pgrazor.Test'], check=True)
