import uk.co.refereesync.MatchPresentation;
public final class MatchPresentationTest {
 static void check(boolean b){if(!b)throw new AssertionError();}
 public static void main(String[] args){
  check(MatchPresentation.status(false,false,true,"Offline").equals("Recovery required"));
  check(MatchPresentation.status(false,false,false,"Offline").contains("Offline"));
  check(MatchPresentation.status(true,false,false,"Syncing").equals("Syncing"));
  check(MatchPresentation.status(true,true,false,"Synced").contains("Synced"));
  check(MatchPresentation.showUndo("id",true,0));
  check(!MatchPresentation.showUndo("id",true,5000));
  check(!MatchPresentation.showUndo("id",false,10));
  check(!MatchPresentation.showUndo("",true,10));
  System.out.println("PASS status and explicit undo presentation");
 }
}
