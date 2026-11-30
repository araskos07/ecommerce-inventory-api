package db.migration;

import com.araskos.ecommerce.approval.ApprovalWindow;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.PreparedStatement;
import java.sql.ResultSet;

/**
 * Fills in the supplier key of the purchases booked before V12 (ADR 0009). The key is a hash of the name
 * normalised in Java (NFKC, look-alikes, case folding), which SQL cannot reproduce, so this step is a Java
 * migration that uses the same code as the application.
 */
public class V12_1__Backfill_supplier_keys extends BaseJavaMigration {

    // Rows read and written per round; the read is paged by id, so memory stays bounded on any table size
    private static final int PAGE = 500;

    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        try (PreparedStatement select = connection.prepareStatement(
                     "select id, supplier_name from buying where supplier_key is null and id > ? order by id limit " + PAGE);
             PreparedStatement update = connection.prepareStatement("update buying set supplier_key = ? where id = ?")) {
            long after = 0;
            int read;
            do {
                read = 0;
                select.setLong(1, after);
                try (ResultSet rows = select.executeQuery()) {
                    while (rows.next()) {
                        after = rows.getLong("id");
                        update.setString(1, ApprovalWindow.supplierKey(rows.getString("supplier_name")));
                        update.setLong(2, after);
                        update.addBatch();
                        read++;
                    }
                }
                if (read > 0) {
                    update.executeBatch();
                }
            } while (read == PAGE);
        }
    }
}
