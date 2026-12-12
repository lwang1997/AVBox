package android.widget;

/** AdapterView 桩：只提供 ListView 用到的两个监听器类型。 */
public class AdapterView<T extends Adapter> {

    public interface OnItemClickListener {
        void onItemClick(AdapterView<?> parent, android.view.View view, int position, long id);
    }

    public interface OnItemLongClickListener {
        boolean onItemLongClick(AdapterView<?> parent, android.view.View view, int position, long id);
    }

    public interface OnItemSelectedListener {
        void onItemSelected(AdapterView<?> parent, android.view.View view, int position, long id);

        void onNothingSelected(AdapterView<?> parent);
    }
}
