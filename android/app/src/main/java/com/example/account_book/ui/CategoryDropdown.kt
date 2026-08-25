package com.example.account_book.ui
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import com.example.account_book.domain.category.Category
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun CategoryDropdown(selected:Category,options:List<Category>,onSelected:(Category)->Unit){var expanded by remember{mutableStateOf(false)};ExposedDropdownMenuBox(expanded,{expanded=!expanded}){OutlinedTextField(selected.name,{},readOnly=true,label={Text("分类")},modifier=Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable,true).fillMaxWidth());ExposedDropdownMenu(expanded,{expanded=false}){options.filter{it.isActive}.forEach{category->DropdownMenuItem({Text(category.name)},{onSelected(category);expanded=false})}}}}
