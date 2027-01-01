package app.omnipaws.browser;

import java.io.*;
import java.util.function.BooleanSupplier;

/** Copy a pre-existing exact private file only after the caller explicitly approves a fresh
 * file-only lease and supplies a validated, user-chosen destination. Never deletes or retries it.
 */
final class GeckoFileExport {
    interface Destination {
        boolean empty() throws IOException;
        OutputStream open() throws IOException;
    }
    static boolean write(GeckoExportPlan plan,GeckoExportPlan.Ticket ticket,DownloadStore store,
                         BooleanSupplier current,Destination destination) {
        BooleanSupplier live=()->plan.writing(ticket)&&current.getAsBoolean();
        try {
            if(!live.getAsBoolean()) return false;
            store.verifyExport(ticket.file,live); // reject expired/modified source before checking destination
            if(!live.getAsBoolean() || !destination.empty() || !live.getAsBoolean()) return false;
            // Provider metadata can take time. Recheck the exact source and authorization before opening.
            store.verifyExport(ticket.file,live);
            if(!live.getAsBoolean()) return false;
            try(OutputStream out=destination.open()){
                if(out==null || !live.getAsBoolean()) return false;
                store.export(ticket.file,out,live);
            }
            return live.getAsBoolean();
        } catch(IOException | RuntimeException failure){return false;}
    }
}
