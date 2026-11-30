package db.migration;

import com.araskos.ecommerce.approval.ApprovalWindow;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/**
 * Fills in the supplier key of the purchases booked before V12 (ADR 0009). The key is a hash of the name
 * normalised in Java (NFKC, look-alikes, case folding), which SQL cannot reproduce, so this step is a Java
 * migration that uses the same code as the application.
 */
public class V12_1__Backfill_supplier_keys extends BaseJavaMigration {

    private static final int BATCH = 500;

    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        try (Statement select = connection.createStatement();
             ResultSet rows = select.executeQuery("select id, supplier_name from buying where supplier_key is null");
             PreparedStatement update = connection.prepareStatement("update buying set supplier_key = ? where id = ?")) {
            int pending = 0;
            while (rows.next()) {
                update.setString(1, ApprovalWindow.supplierKey(rows.getString("supplier_name")));
                update.setLong(2, rows.getLong("id"));
                update.addBatch();
                if (++pending == BATCH) {
                    update.executeBatch();
                    pending = 0;
                }
            }
            if (pending > 0) {
                update.executeBatch();
            }
        }
    }
}
