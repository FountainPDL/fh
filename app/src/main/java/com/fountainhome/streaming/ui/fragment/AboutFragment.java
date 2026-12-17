package com.fountainhome.streaming.ui.fragment;
import android.os.Bundle;
import android.view.*;
import androidx.annotation.*;
import androidx.fragment.app.Fragment;
import com.fountainhome.streaming.databinding.FragmentAboutBinding;
public class AboutFragment extends Fragment {
    private FragmentAboutBinding b;
    @Nullable @Override public View onCreateView(@NonNull LayoutInflater i,@Nullable ViewGroup c,@Nullable Bundle s){b=FragmentAboutBinding.inflate(i,c,false);return b.getRoot();}
    @Override public void onViewCreated(@NonNull View v,@Nullable Bundle s){super.onViewCreated(v,s);b.helpBtn.setOnClickListener(x->requireActivity().getSupportFragmentManager().beginTransaction().replace(com.fountainhome.streaming.R.id.fragment_container,new HelpFragment()).addToBackStack(null).commit());b.updateBtn.setOnClickListener(x->{b.updateBtn.setText("Checking\u2026");com.fountainhome.streaming.service.UpdateChecker.check(requireActivity(),(r,err)->{if(b==null)return;b.updateBtn.setText("Check for updates");if(r==null){android.widget.Toast.makeText(requireContext(),err,android.widget.Toast.LENGTH_SHORT).show();return;}if(r.newer)com.fountainhome.streaming.service.UpdateChecker.show(requireActivity(),r,false);else android.widget.Toast.makeText(requireContext(),"You have the latest version ("+com.fountainhome.streaming.BuildConfig.VERSION_NAME+")",android.widget.Toast.LENGTH_LONG).show();});});b.termsBtn.setOnClickListener(x->{android.widget.TextView tv=new android.widget.TextView(requireContext());tv.setPadding(48,24,48,8);tv.setTextSize(13);tv.setText(com.fountainhome.streaming.service.Terms.TEXT);android.widget.ScrollView sv=new android.widget.ScrollView(requireContext());sv.addView(tv);new android.app.AlertDialog.Builder(requireContext()).setView(sv).setPositiveButton("Close",null).show();});b.backBtn.setOnClickListener(x->requireActivity().onBackPressed());b.versionText.setText("Version "+com.fountainhome.streaming.BuildConfig.VERSION_NAME+"  \u2014  by FountainPDL");}
    @Override public void onDestroyView(){super.onDestroyView();b=null;}
}
