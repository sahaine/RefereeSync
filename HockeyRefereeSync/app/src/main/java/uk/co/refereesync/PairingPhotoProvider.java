package uk.co.refereesync;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Grants the camera access only to a temporary QR photo, never match files. */
public final class PairingPhotoProvider extends ContentProvider {
    public static final Uri URI=Uri.parse("content://uk.co.refereesync.prototype.pairing/photo");
    static File file(Context c){return new File(c.getCacheDir(),"pairing-qr.jpg");}
    public boolean onCreate(){return true;}
    private void check(Uri uri){if(!URI.equals(uri))throw new IllegalArgumentException("Unknown URI");}
    public String getType(Uri uri){check(uri);return "image/jpeg";}
    public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        check(uri);return ParcelFileDescriptor.open(file(getContext()),ParcelFileDescriptor.parseMode(mode));
    }
    public Cursor query(Uri uri,String[] cols,String sel,String[] args,String sort){
        check(uri);if(cols==null)cols=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor c=new MatrixCursor(cols);Object[] row=new Object[cols.length];
        for(int i=0;i<cols.length;i++)if(OpenableColumns.DISPLAY_NAME.equals(cols[i]))row[i]="pairing.jpg";
        else if(OpenableColumns.SIZE.equals(cols[i]))row[i]=file(getContext()).length();
        c.addRow(row);return c;
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
