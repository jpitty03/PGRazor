package dev.pgrazor;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class AccountsDialogSearchTest {
    private static final String[] labels={"Alpha","Beta","Alphabet","Straße","Multi  Space","Last"};

    private static void require(boolean ok,String detail) {
        if(!ok)throw new AssertionError(detail);
    }

    private static List<View> flatten(View root) {
        List<View> all=new ArrayList<>();
        all.add(root);
        if(root instanceof ViewGroup){
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++)all.addAll(flatten(group.getChildAt(i)));
        }
        return all;
    }

    private static AlertDialog open(int count,boolean ready) {
        AccountProfiles.store=new AccountProfileStore();
        AccountProfiles.ready=ready;
        AccountProfiles.switchedTo=null;
        for(int i=0;i<count;i++)AccountProfiles.store.profiles.add(new AccountProfileStore.Profile(
            Character.toString((char)('a'+i)),labels[i]));
        AccountsDialog.show(new Activity());
        AlertDialog dialog=AlertDialog.latest;
        require(dialog!=null&&"Accounts".equals(dialog.title),"Account picker failed to open");
        return dialog;
    }

    private static EditText search(AlertDialog dialog) {
        for(View v:flatten(dialog.content)){
            if(v instanceof EditText && v.isShown() && "Search accounts".contentEquals(((EditText)v).getHint()))
                return (EditText)v;
        }
        return null;
    }

    private static EditText requireSearch(AlertDialog dialog) {
        EditText input=search(dialog);
        require(input!=null,"Six profiles must show Search accounts");
        return input;
    }

    private static boolean visible(AlertDialog dialog,String text) {
        return flatten(dialog.content).stream().anyMatch(v->v instanceof TextView&&v.isShown()
            &&text.contentEquals(((TextView)v).getText()));
    }

    private static List<String> visibleProfiles(AlertDialog dialog) {
        List<String> order=new ArrayList<>();
        for(View v:flatten(dialog.content)){
            if(!(v instanceof TextView)||v instanceof EditText||!v.isShown())continue;
            String label=((TextView)v).getText().toString().replace(" (current)","").replace(" · Main","");
            if(Arrays.asList(labels).contains(label))order.add(label);
        }
        return order;
    }

    private static void order(AlertDialog dialog,String... labels) {
        require(visibleProfiles(dialog).equals(Arrays.asList(labels)),
            "Expected ordered visible profiles "+Arrays.asList(labels)+", got "+visibleProfiles(dialog));
    }

    private static void searchAndClear() {
        AlertDialog dialog=open(6,true);
        require(visible(dialog,"Beta (current)"),"Current marker visible with empty query");
        order(dialog,labels);
        EditText input=requireSearch(dialog);
        int listing=AccountProfiles.store.listCalls, locationReads=AccountProfiles.store.locationReads;

        input.setText("  aLpHa  ");
        order(dialog,"Alpha","Alphabet");
        require(visible(dialog,"2 matches"),"Result count reflects visible profiles");
        require(visible(dialog,"Current account: Beta"),"Filtered-out current account still identified");
        require(visible(dialog,"Add account"),"Add action remains visible during search");
        input.setText("Beta");
        order(dialog,"Beta");
        require(visible(dialog,"Beta (current)"),"Filter preserves the current row marker");
        require(!visible(dialog,"Current account: Beta"),"No extra marker when current row is visible");

        input.setText("no-such-account");
        order(dialog);
        require(visible(dialog,"No saved accounts match “no-such-account”."),"Query-specific empty state");
        require(visible(dialog,"Current account: Beta"),"Current account stays visible in empty state");

        Button clear=null;
        for(View v:flatten(dialog.content)){
            if(v instanceof Button&&v.isShown()&&"Clear search".contentEquals(((Button)v).getText())){
                clear=(Button)v;
                break;
            }
        }
        require(clear!=null&&clear.performClick(),"A visible Clear search action restores the list");
        require(!clear.isShown(),"Clear is hidden when the field is empty");
        require(input.getText().length()==0,"Clear empties the field in place");
        order(dialog,labels);
        require(!visible(dialog,"No saved accounts match “no-such-account”."),"Empty-state message clears");
        require(!visible(dialog,"Current account: Beta"),"Filtered-out marker clears");
        require(AccountProfiles.store.listCalls==listing && AccountProfiles.store.locationReads==locationReads,
            "Query and clear must not reload profile rows or their coordinates");
        require(AccountProfiles.store.mutations==0,"Filtering must not mutate store or active account");

        input.setText("alphabet");
        for(View v:flatten(dialog.content)){
            if(v instanceof Button && v.isShown() && "Switch".contentEquals(((Button)v).getText())){
                require(v.performClick(),"Visible switch works");
                break;
            }
        }
        AlertDialog confirmation=AlertDialog.latest;
        require("Switch to Alphabet?".equals(confirmation.title),"Existing switch confirms the matched profile");
        require(AccountProfiles.store.mutations==0,"Switch does not mutate before confirmation");
        confirmation.positive.onClick(confirmation,0);
        require("c".equals(AccountProfiles.switchedTo)&&AccountProfiles.store.mutations==1,
            "Existing switch path preserves the profile id");
    }

    private static void matching() {
        AlertDialog dialog=open(6,true);
        EditText input=requireSearch(dialog);
        android.icu.lang.UCharacter.calls=0;
        input.setText("STRASSE");
        order(dialog,"Straße");
        input.setText(" \t mUlTi \t   sPaCe \n ");
        order(dialog,"Multi  Space");
        require(android.icu.lang.UCharacter.calls>0,"Matching uses Android ICU folding");
        require(AccountProfiles.store.mutations==0,"Unicode and whitespace matching never touch the store");
    }

    private static void boundary() {
        AlertDialog five=open(5,true);
        require(search(five)==null,"Exactly five profiles must not show search");
        order(five,"Alpha","Beta","Alphabet","Straße","Multi  Space");
        requireSearch(open(6,true));
    }

    private static void resetOutsideFilter() {
        AlertDialog dialog=open(6,false);
        require(visible(dialog,"Reset sign-in choices"),"Reset visible when it was visible before search");
        requireSearch(dialog).setText("no-such-account");
        order(dialog);
        require(visible(dialog,"Reset sign-in choices"),"Reset still visible without matches");
        require(visible(dialog,"Add account"),"Add remains present, even when disabled");
        require(AccountProfiles.store.mutations==0,"Filtering never invokes account actions");
    }

    private static void keyboardLayout(){
        AlertDialog dialog=open(6,true);
        ViewGroup body=(ViewGroup)dialog.content;
        require(body.getChildCount()==2,"Only search controls and the scroll container may occupy fixed vertical space");
        require(flatten(body.getChildAt(0)).contains(requireSearch(dialog)),"Search stays outside the scrolling results");
        require(body.getChildAt(1) instanceof ScrollView,"Results use the remaining height");
        List<View> content=flatten(body.getChildAt(1));
        require(content.stream().anyMatch(v->v instanceof TextView&&"Global settings".contentEquals(((TextView)v).getText())),
            "Global settings must scroll, not squeeze the results");
        require(content.stream().anyMatch(v->v instanceof TextView&&"Add account".contentEquals(((TextView)v).getText())),
            "Add remains in the scrolling area");
        requireSearch(dialog).setText("Alphabet");
        order(dialog,"Alphabet");
        require(content.stream().anyMatch(v->v instanceof Button&&v.isShown()
            &&"Switch".contentEquals(((Button)v).getText())),"Filtered switch remains in scrolling results");
        Button delete=(Button)content.stream().filter(v->v instanceof Button&&v.isShown()
            &&"Delete".contentEquals(((Button)v).getText())).findFirst().orElseThrow();
        require(delete.performClick(),"Delete still opens confirmation");
        AlertDialog.latest.positive.onClick(AlertDialog.latest,0);
        require(!body.getChildAt(0).isShown(),"Deleting down to five frees the entire search-bar space");
        order(dialog,"Alpha","Beta","Straße","Multi  Space","Last");

        AlertDialog five=open(5,true);
        ViewGroup old=(ViewGroup)five.content;
        require(search(five)==null&&old.getChildCount()>2,"Five-profile layout stays as before");
    }

    public static void main(String[] args) {
        switch(args[0]){
            case "search": searchAndClear();break;
            case "matching": matching();break;
            case "six-versus-five": boundary();break;
            case "reset": resetOutsideFilter();break;
            case "keyboard-layout": keyboardLayout();break;
            default:throw new AssertionError(args[0]);
        }
        System.out.println("PASS "+args[0]);
    }
}
