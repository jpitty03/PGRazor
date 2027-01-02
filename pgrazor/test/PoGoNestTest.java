package dev.pgrazor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class PoGoNestTest {
    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            String page = new String(Files.readAllBytes(Paths.get(args[0])),StandardCharsets.UTF_8);
            PoGoNest live = PoGoNest.convert(page,System.currentTimeMillis()/1000);
            System.out.println("PoGO Nest reports: " + live.reports.size());
            return;
        }
        String row = "{park:'a123',name:'Pond & <Park>',img:'/api/pokemon/scaled/128/010.webp',"
            + "map:'https://pogonest.com/map/?park=a123&ll=1.234,-5.6',old:0,t:250,by:'omit-me'}";
        String page = "var FIRST = {page:1,sort:'new',mig:100,next:400,live:1,items:[" + row + ","
            + row.replace("old:0","old:1") + "," + row.replace("t:250","t:401") + "]};\r\n";
        PoGoNest edition = PoGoNest.convert(page,300);
        PoGoNest.Report r = edition.reports.get(0);
        if (edition.reports.size()!=1 || r.dex!=10 || r.lat!=1.234 || r.lon!=-5.6
                || !r.place.equals("Pond & <Park>") || r.at!=250 || !edition.active(399)
                || edition.active(400) || edition.active(99)) throw new AssertionError();
        String mixed = page.replace("items:[","items:[null,{},"
            + row.replace("1.234","99.0") + "," + row.replace("t:250","t:220") + ",")
            .replace("]};","," + row.replace("1.234","1.2340").replace("t:250","t:210") + "]};");
        PoGoNest clean = PoGoNest.convert(mixed,300);
        if (clean.reports.size()!=1 || clean.reports.get(0).at!=250) throw new AssertionError("Bad rows or older duplicates changed the snapshot");
        for (String bad : new String[]{page.replace("t:250","t:50"),page.replace("park=a123","park=b234"),
                page.replace("next:400","next:300"),page.replace("next:400","next:9999999"),
                page.replace("var FIRST","var SECOND"),page.replace("1.234","91.234")}) {
            try {
                PoGoNest.convert(bad,300);
                throw new AssertionError("Unsafe page");
            } catch (java.io.IOException expected) {}
        }
    }
}
