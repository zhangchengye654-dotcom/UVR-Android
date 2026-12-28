package app.uvr.mobile;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** The installer may read exactly one file. No path segments are used as filenames. */
public final class UpgradeProvider extends ContentProvider {
    static final Uri URI=Uri.parse("content://app.uvr.mobile.upgrade/update.apk");
    static final String MIME="application/vnd.android.package-archive";
    static String currentName(Context c){
        Catalog.Asset pkg=Updates.available(c);
        return pkg!=null && pkg.exists(c)?pkg.name:"";
    }
    public boolean onCreate(){return true;}
    public String getType(Uri u){return URI.equals(u)?MIME:null;}
    public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        String name=currentName(getContext());
        if(!URI.equals(u)||name.isEmpty()||!"r".equals(mode))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(new File(getContext().getFilesDir(),name),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri uri,String[] cols,String where,String[] args,String order){
        if(!URI.equals(uri))return null;
        String name=currentName(getContext());
        if(cols==null)cols=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor cursor=new MatrixCursor(cols);
        if(!name.isEmpty()){
            MatrixCursor.RowBuilder r=cursor.newRow();
            for(String col:cols){
                if(OpenableColumns.DISPLAY_NAME.equals(col))r.add(name);
                else if(OpenableColumns.SIZE.equals(col))r.add(new File(getContext().getFilesDir(),name).length());
                else r.add(null);
            }
        }
        return cursor;
    }
    public int delete(Uri u,String a,String[] b){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String a,String[] b){throw new UnsupportedOperationException();}
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
}
